package vn.mep.accounting.internal.fx;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.gl.ForeignAmount;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.masterdata.ExchangeRateInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StepUp;

/**
 * Chứng từ đánh giá lại số dư ngoại tệ ACC-FX (ADR 0041, bước 4c): lập cho một tháng (hệ thống tính dòng từ sổ cái và tỷ giá cuối
 * tháng, người dùng chỉ chọn tài khoản 413/515/635), tính lại, xóa nháp, trình và đảo ({@code accounting.fx-revaluation:create}), duyệt
 * và trả về ({@code :approve}), xem ({@code :read}). Cùng khuôn với khấu trừ thuế GTGT (ADR 0040):
 * <ul>
 *   <li>Mỗi tháng một chứng từ còn hiệu lực. Số dư đọc lũy kế đến cuối tháng nên chứng từ của tháng trước không được lập, trình,
 *       duyệt hay đảo khi tháng sau đã có chứng từ còn hiệu lực ({@code FX_REVALUATION_INVALID}).</li>
 *   <li>Lúc trình và duyệt, dòng tính lại từ sổ cái và bảng tỷ giá phải trùng chứng từ (cả {@code seq} của dòng tỷ giá), nếu không là
 *       {@code FX_REVALUATION_STALE}: tính lại rồi trình lại.</li>
 *   <li>Duyệt đủ cấp thì cùng transaction ghi bút toán {@code MANUAL} qua {@link GeneralLedger#postFxRevaluation} rồi {@code POSTED}.
 *       Duyệt <b>phiếu đảo</b> đòi đăng nhập hai lớp (ADR 0023).</li>
 * </ul>
 */
@Service
public class FxRevaluationRunService {

    static final String TOPIC = "acc.fx_revaluation_run";

    /** Khóa advisory theo tenant: lập và duyệt chứng từ đánh giá lại xếp hàng để thứ tự các tháng không bị đảo lộn. */
    private static final String RUN_LOCK = "acc.fx_revaluation_run";

    /** Tài khoản mặc định theo mục 6: chênh lệch tỷ giá, lãi và lỗ tài chính. */
    static final FxRevaluationRun.Accounts DEFAULT_ACCOUNTS = new FxRevaluationRun.Accounts("413", "515", "635");

    private final FxRevaluationRunRepository runs;
    private final FxBalanceReader balances;
    private final MasterDataApi masterData;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final StepUp stepUp;

    FxRevaluationRunService(
            FxRevaluationRunRepository runs,
            FxBalanceReader balances,
            MasterDataApi masterData,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            StepUp stepUp) {
        this.runs = runs;
        this.balances = balances;
        this.masterData = masterData;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.platform = platform;
        this.stepUp = stepUp;
    }

    /**
     * Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.fx-revaluation:read')")
    @Transactional(readOnly = true)
    public Page<FxRevaluationRun> page(
            LocalDate from, LocalDate to, @Nullable DocumentStatus status, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return status == null
                ? runs.findByDocDateBetween(from, to, pageable)
                : runs.findByDocDateBetweenAndStatus(from, to, status, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.fx-revaluation:read')")
    @Transactional(readOnly = true)
    public FxRevaluationRun get(UUID id) {
        return loaded(find(id));
    }

    /**
     * Lập chứng từ nháp cho tháng {@code year}/{@code month}: tính dòng từ sổ cái và tỷ giá đến cuối tháng. Ba tài khoản bỏ trống thì
     * là 413, 515, 635; chọn tài khoản chi tiết thì số hiệu phải bắt đầu bằng đúng số hiệu đó (kiểm hạch toán được lúc trình).
     *
     * @throws BusinessException {@code VALIDATION}, {@code FX_REVALUATION_INVALID}, {@code MEP-MD-EXCHANGE-RATE-NOT-FOUND}
     */
    @PreAuthorize("hasAuthority('accounting.fx-revaluation:create')")
    @Transactional
    public FxRevaluationRun create(
            UUID orgUnitId,
            int year,
            int month,
            @Nullable String differenceAccount,
            @Nullable String gainAccount,
            @Nullable String lossAccount,
            @Nullable String description) {
        YearMonth period = period(year, month);
        FxRevaluationRun.Accounts accounts = accounts(differenceAccount, gainAccount, lossAccount);
        locks.exclusive(RUN_LOCK);
        if (runs.countEffective(year, month, DocumentStatus.POSTED) > 0) {
            throw new BusinessException(
                    AccountingErrorCode.FX_REVALUATION_INVALID,
                    "Tháng " + month + "/" + year
                            + " đã có chứng từ đánh giá lại ngoại tệ còn hiệu lực; đảo chứng từ cũ nếu cần tính lại.");
        }
        requireNoLaterRun(period);
        String text = description == null || description.isBlank()
                ? "Đánh giá lại số dư ngoại tệ tháng " + month + "/" + year
                : description.strip();
        FxRevaluationRun saved =
                runs.saveAndFlush(new FxRevaluationRun(orgUnitId, period, accounts, text, compute(period)));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Tính lại dòng của chứng từ nháp theo sổ cái và bảng tỷ giá hiện tại (sau khi có bút toán, tỷ giá mới hoặc chứng từ bị báo
     * {@code FX_REVALUATION_STALE}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code FX_REVALUATION_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.fx-revaluation:create')")
    @Transactional
    public FxRevaluationRun recalculate(UUID id, long expectedVersion) {
        FxRevaluationRun run = runs.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(run, expectedVersion + 1);
        if (run.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không tính lại được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        requireDraft(run, "Chỉ tính lại được chứng từ đánh giá lại ngoại tệ còn nháp.");
        run.replaceLines(compute(run.period()));
        FxRevaluationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.fx-revaluation:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        FxRevaluationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        requireDraft(run, "Chỉ xóa được chứng từ đánh giá lại ngoại tệ còn nháp.");
        runs.delete(run);
        runs.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm dòng còn đúng với sổ cái và bảng tỷ giá, kiểm như lúc ghi sổ (tài khoản, kỳ đang mở) rồi chuyển sang chờ
     * duyệt.
     *
     * @throws BusinessException {@code FX_REVALUATION_STALE}, {@code FX_REVALUATION_INVALID}, các lỗi của sổ cái,
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.fx-revaluation:create')")
    @Transactional
    public FxRevaluationRun submit(UUID id, @Nullable String comment) {
        FxRevaluationRun run = loaded(find(id));
        requireNoLaterRun(run.period());
        if (run.getReversalOfId() == null) {
            requireFresh(run);
        }
        ledger.checkFxRevaluation(
                run.getOrgUnitId(), run.getDocDate(), ledgerLines(run), run.getReversalOfId() != null);
        lifecycle.submit(run, comment);
        FxRevaluationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì kiểm lại thứ tự tháng và dòng dưới khóa, ghi bút toán và chuyển {@code POSTED} trong cùng
     * transaction. Duyệt phiếu đảo đòi đăng nhập hai lớp ở mỗi cấp (ADR 0023).
     *
     * @throws BusinessException {@code CONFLICT}, {@code FX_REVALUATION_STALE}, {@code FX_REVALUATION_INVALID}, các lỗi của khung
     *     chứng từ và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.fx-revaluation:approve')")
    @Transactional
    public FxRevaluationRun approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        FxRevaluationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        boolean reversal = run.getReversalOfId() != null;
        if (reversal) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(run, comment, exceptionReason);
        FxRevaluationRun saved = runs.saveAndFlush(run);
        if (status == DocumentStatus.APPROVED) {
            // Thứ tự khóa của AccountingLocks: cây tài khoản, rồi khóa xếp hàng các chứng từ đánh giá lại, rồi ghi sổ.
            // Cây tài khoản lấy độc quyền (ghi sổ thường chỉ lấy chia sẻ) để không bút toán nào ghi xen giữa lúc so lại
            // số dư và lúc commit (như ADR 0040, mục 6); bước ghi sổ lấy lại khóa chia sẻ trong cùng phiên, không tự
            // chặn.
            locks.exclusive(AccountingLocks.ACCOUNT_TREE);
            locks.exclusive(RUN_LOCK);
            loaded(saved);
            requireNoLaterRun(saved.period());
            if (!reversal) {
                requireFresh(saved);
            }
            ledger.postFxRevaluation(posting(saved));
            lifecycle.markPosted(saved);
            saved = runs.saveAndFlush(saved);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Trả chứng từ đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.fx-revaluation:approve')")
    @Transactional
    public FxRevaluationRun returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        FxRevaluationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        lifecycle.returnToDraft(run, comment);
        FxRevaluationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của chứng từ đã ghi sổ: cùng dòng, ghi đúng ngày chứng từ gốc (cuối tháng) để số dư của tháng đó không bị
     * đánh giá lại hai lần; {@code docDate} bỏ trống hoặc phải bằng ngày chứng từ gốc. Chỉ đảo được khi các tháng sau không còn chứng
     * từ đánh giá lại còn hiệu lực, nên đảo theo thứ tự ngược, và kỳ của ngày đó phải còn mở khi duyệt.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}, {@code FX_REVALUATION_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.fx-revaluation:create')")
    @Transactional
    public FxRevaluationRun reverse(UUID id, @Nullable LocalDate docDate, @Nullable String description) {
        FxRevaluationRun original = runs.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ đánh giá lại ngoại tệ đã ghi sổ.");
        }
        if (original.getReversalOfId() != null) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE,
                    "Chứng từ " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        }
        runs.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        if (docDate != null && !docDate.equals(original.getDocDate())) {
            throw new BusinessException(
                    AccountingErrorCode.FX_REVALUATION_INVALID,
                    "Phiếu đảo chứng từ đánh giá lại ngoại tệ phải ghi đúng ngày chứng từ gốc " + original.getDocDate()
                            + ".");
        }
        locks.exclusive(RUN_LOCK);
        requireNoLaterRun(original.period());
        String text = description == null || description.isBlank()
                ? "Đảo chứng từ đánh giá lại ngoại tệ " + original.getDocNo()
                : description.strip();
        FxRevaluationRun saved = runs.saveAndFlush(FxRevaluationRun.reversalOf(original, text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('accounting.fx-revaluation:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /**
     * Dòng của tháng theo sổ cái và tỷ giá đến cuối tháng; không có cặp nào có chênh lệch thì báo lỗi. Thiếu tỷ giá của một ngoại tệ
     * đang có số dư là {@code MEP-MD-EXCHANGE-RATE-NOT-FOUND} (không bỏ qua im lặng loại tiền đó).
     */
    private List<FxRevaluationRunLine.Content> compute(YearMonth period) {
        List<FxRevaluationRunLine.Content> lines = current(period);
        if (!FxRevaluation.hasDifference(lines)) {
            throw new BusinessException(
                    AccountingErrorCode.FX_REVALUATION_INVALID,
                    "Tháng " + period.getMonthValue() + "/" + period.getYear()
                            + " không có số dư ngoại tệ nào chênh lệch với tỷ giá cuối tháng để đánh giá lại.");
        }
        return lines;
    }

    private List<FxRevaluationRunLine.Content> current(YearMonth period) {
        LocalDate end = period.atEndOfMonth();
        Map<String, ExchangeRateInfo> rates = new HashMap<>();
        return FxRevaluation.lines(
                balances.balances(end),
                currency -> rates.computeIfAbsent(currency, code -> masterData.exchangeRate(code, end)));
    }

    /** Dòng tính lại từ sổ cái và bảng tỷ giá phải đúng như trên chứng từ (cùng cặp, cùng số, cùng dòng tỷ giá). */
    private void requireFresh(FxRevaluationRun run) {
        List<FxRevaluationRunLine.Content> now = current(run.period());
        List<FxRevaluationRunLine.Content> recorded =
                run.sortedLines().stream().map(FxRevaluationRunLine::content).toList();
        if (!sameContent(now, recorded)) {
            throw new BusinessException(
                    AccountingErrorCode.FX_REVALUATION_STALE,
                    "Số dư ngoại tệ của sổ cái hoặc tỷ giá cuối tháng đã đổi so với lúc tính chứng từ đánh giá lại; tính lại rồi"
                            + " trình duyệt lại.",
                    List.of(new FieldViolation(
                            "lines",
                            "Chênh lệch ròng theo sổ cái hiện tại là " + net(now).toPlainString() + ", chứng từ ghi "
                                    + net(recorded).toPlainString() + ".")));
        }
    }

    private static boolean sameContent(List<FxRevaluationRunLine.Content> a, List<FxRevaluationRunLine.Content> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).sameAs(b.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static BigDecimal net(List<FxRevaluationRunLine.Content> contents) {
        return contents.stream().map(FxRevaluationRunLine.Content::difference).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Đánh giá lại theo số dư lũy kế: không lập, duyệt hay đảo chứng từ của một tháng khi tháng sau đã có chứng từ còn hiệu lực. */
    private void requireNoLaterRun(YearMonth period) {
        if (runs.countEffectiveAfter(period.getYear(), period.getMonthValue(), DocumentStatus.POSTED) > 0) {
            throw new BusinessException(
                    AccountingErrorCode.FX_REVALUATION_INVALID,
                    "Đã có chứng từ đánh giá lại ngoại tệ còn hiệu lực ở tháng sau tháng " + period.getMonthValue()
                            + "/" + period.getYear()
                            + "; đảo hoặc xóa chúng trước (đánh giá lại tính theo số dư lũy kế).");
        }
    }

    /**
     * Dòng bút toán theo thứ tự cố định (mục 6, ADR 0041 quyết định 5): mỗi dòng chứng từ có chênh lệch thành một dòng của tài khoản
     * được đánh giá (mang ngoại tệ, số ngoại tệ 0, tỷ giá đã áp) và một dòng 413 đối ứng; rồi kết chuyển số ròng của 413 phát sinh
     * trong chứng từ: Nợ 413 / Có 515 khi lãi, Nợ 635 / Có 413 khi lỗ, nên 413 về 0. Phiếu đảo đổi bên từng dòng.
     */
    private static List<LedgerLine> ledgerLines(FxRevaluationRun run) {
        String text = run.getDescription();
        String difference = run.getDifferenceAccount();
        List<LedgerLine> lines = new ArrayList<>();
        BigDecimal net = BigDecimal.ZERO;
        for (FxRevaluationRunLine line : run.sortedLines()) {
            BigDecimal amount = line.getDifference();
            if (amount.signum() == 0) {
                continue;
            }
            ForeignAmount foreign = new ForeignAmount(line.getCurrency(), BigDecimal.ZERO, line.getAppliedRate());
            BigDecimal abs = amount.abs();
            if (amount.signum() > 0) {
                lines.add(new LedgerLine(
                        line.getAccountCode(), abs, BigDecimal.ZERO, text, null, null, null, null, foreign));
                lines.add(new LedgerLine(difference, BigDecimal.ZERO, abs, text, null, null, null));
            } else {
                lines.add(new LedgerLine(difference, abs, BigDecimal.ZERO, text, null, null, null));
                lines.add(new LedgerLine(
                        line.getAccountCode(), BigDecimal.ZERO, abs, text, null, null, null, null, foreign));
            }
            net = net.add(amount);
        }
        if (net.signum() > 0) {
            lines.add(new LedgerLine(difference, net, BigDecimal.ZERO, text, null, null, null));
            lines.add(new LedgerLine(run.getGainAccount(), BigDecimal.ZERO, net, text, null, null, null));
        } else if (net.signum() < 0) {
            BigDecimal loss = net.negate();
            lines.add(new LedgerLine(run.getLossAccount(), loss, BigDecimal.ZERO, text, null, null, null));
            lines.add(new LedgerLine(difference, BigDecimal.ZERO, loss, text, null, null, null));
        }
        return run.getReversalOfId() != null
                ? lines.stream().map(LedgerLine::reversed).toList()
                : lines;
    }

    private LedgerPosting posting(FxRevaluationRun run) {
        UUID reversalOfEntry = null;
        UUID original = run.getReversalOfId();
        if (original != null) {
            reversalOfEntry = ledger.manualEntryOf(FxRevaluationRun.DOCUMENT_TYPE, original)
                    .orElseThrow(() -> new IllegalStateException(
                            "Chứng từ đánh giá lại gốc " + original + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                run.getOrgUnitId(),
                run.getDocDate(),
                LedgerSource.MANUAL,
                FxRevaluationRun.DOCUMENT_TYPE,
                run.requireId(),
                run.getDocNo(),
                null,
                reversalOfEntry,
                run.getDescription(),
                ledgerLines(run));
    }

    /** Ba tài khoản của bút toán: bỏ trống là mặc định, chọn thì phải là tài khoản đó hoặc tài khoản chi tiết dưới nó. */
    private static FxRevaluationRun.Accounts accounts(
            @Nullable String difference, @Nullable String gain, @Nullable String loss) {
        List<FieldViolation> violations = new ArrayList<>();
        String d = account("differenceAccount", difference, DEFAULT_ACCOUNTS.difference(), violations);
        String g = account("gainAccount", gain, DEFAULT_ACCOUNTS.gain(), violations);
        String l = account("lossAccount", loss, DEFAULT_ACCOUNTS.loss(), violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Tài khoản của bút toán không hợp lệ.", violations);
        }
        return new FxRevaluationRun.Accounts(d, g, l);
    }

    private static String account(
            String field, @Nullable String value, String prefix, List<FieldViolation> violations) {
        if (value == null || value.isBlank()) {
            return prefix;
        }
        String code = value.strip().toUpperCase(Locale.ROOT);
        if (!code.startsWith(prefix) || code.length() > 20) {
            violations.add(new FieldViolation(field, "Số hiệu phải bắt đầu bằng " + prefix + ", tối đa 20 ký tự."));
        }
        return code;
    }

    private static YearMonth period(int year, int month) {
        if (year < 2000 || year > 2999 || month < 1 || month > 12) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Tháng đánh giá lại không hợp lệ.",
                    List.of(new FieldViolation("month", "Tháng từ 1 đến 12, năm từ 2000 đến 2999.")));
        }
        return YearMonth.of(year, month);
    }

    private static void requireDraft(FxRevaluationRun run, String message) {
        if (run.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    private FxRevaluationRun find(UUID id) {
        return runs.findById(id).orElseThrow(() -> notFound(id));
    }

    private static FxRevaluationRun loaded(FxRevaluationRun run) {
        run.sortedLines();
        return run;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ đánh giá lại ngoại tệ " + id);
    }
}
