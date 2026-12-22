package vn.mep.accounting.internal.closing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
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
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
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
 * Chứng từ kết chuyển xác định kết quả kinh doanh ACC-CLOSE (ADR 0042): lập cho một tháng (hệ thống tính dòng từ số dư sổ cái cuối
 * tháng, người dùng chỉ chọn tài khoản nhận 511/911/4212), tính lại, xóa nháp, trình và đảo ({@code accounting.closing:create}), duyệt
 * và trả về ({@code :approve}), xem ({@code :read}). Khác khấu trừ GTGT và đánh giá lại ngoại tệ:
 * <ul>
 *   <li>Một tháng có thể có nhiều chứng từ đã ghi sổ: mỗi chứng từ kết chuyển số dư <b>còn lại</b> đến cuối tháng, nên bút toán ghi
 *       thêm sau lần kết chuyển được kết chuyển bằng chứng từ bổ sung, không phải đảo. Mỗi tháng chỉ một chứng từ chưa ghi sổ.</li>
 *   <li>Đúng thứ tự tháng: không lập, trình hay duyệt chứng từ của một tháng khi cuối tháng trước còn số dư chưa kết chuyển (nếu
 *       không, số dư của tháng trước bị kết chuyển vào tháng này). Đảo thì không bị chặn: số dư được trả về đúng tháng của nó.</li>
 *   <li>Lúc trình và duyệt, dòng tính lại từ sổ cái phải trùng chứng từ, nếu không là {@code CLOSING_STALE}.</li>
 *   <li>Duyệt đủ cấp thì cùng transaction ghi bút toán nguồn {@code CLOSING} qua {@link GeneralLedger#post} rồi {@code POSTED}. Duyệt
 *       <b>phiếu đảo</b> đòi đăng nhập hai lớp (ADR 0023).</li>
 * </ul>
 */
@Service
public class ClosingRunService {

    static final String TOPIC = "acc.closing_run";

    /** Khóa advisory theo tenant: lập, đảo và duyệt chứng từ kết chuyển xếp hàng. */
    private static final String RUN_LOCK = "acc.closing_run";

    /** Tài khoản nhận mặc định theo mục 6: doanh thu nhận giảm trừ, xác định kết quả, lợi nhuận chưa phân phối năm nay. */
    static final Closing.Accounts DEFAULT_ACCOUNTS = new Closing.Accounts("511", "911", "4212");

    private final ClosingRunRepository runs;
    private final ClosingBalanceReader balances;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final StepUp stepUp;

    ClosingRunService(
            ClosingRunRepository runs,
            ClosingBalanceReader balances,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            StepUp stepUp) {
        this.runs = runs;
        this.balances = balances;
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
    @PreAuthorize("hasAuthority('accounting.closing:read')")
    @Transactional(readOnly = true)
    public Page<ClosingRun> page(LocalDate from, LocalDate to, @Nullable DocumentStatus status, Pageable pageable) {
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

    @PreAuthorize("hasAuthority('accounting.closing:read')")
    @Transactional(readOnly = true)
    public ClosingRun get(UUID id) {
        return loaded(find(id));
    }

    /**
     * Lập chứng từ nháp cho tháng {@code year}/{@code month}: tính dòng từ số dư sổ cái đến cuối tháng. Ba tài khoản bỏ trống thì là
     * 511, 911, 4212; chọn tài khoản chi tiết thì số hiệu phải bắt đầu bằng đúng số hiệu đó (kiểm hạch toán được lúc trình).
     *
     * @throws BusinessException {@code VALIDATION}, {@code CLOSING_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.closing:create')")
    @Transactional
    public ClosingRun create(
            UUID orgUnitId,
            int year,
            int month,
            @Nullable String revenueAccount,
            @Nullable String resultAccount,
            @Nullable String retainedAccount,
            @Nullable String description) {
        YearMonth period = period(year, month);
        Closing.Accounts accounts = accounts(revenueAccount, resultAccount, retainedAccount);
        locks.exclusive(RUN_LOCK);
        requireNoUnposted(period);
        requirePreviousClosedOut(period);
        String text = description == null || description.isBlank()
                ? "Kết chuyển xác định kết quả kinh doanh tháng " + month + "/" + year
                : description.strip();
        ClosingRun saved =
                runs.saveAndFlush(new ClosingRun(orgUnitId, period, accounts, text, compute(period, accounts)));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Tính lại dòng của chứng từ nháp theo số dư sổ cái hiện tại (sau khi có bút toán mới hoặc chứng từ bị báo
     * {@code CLOSING_STALE}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code CLOSING_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.closing:create')")
    @Transactional
    public ClosingRun recalculate(UUID id, long expectedVersion) {
        ClosingRun run = runs.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(run, expectedVersion + 1);
        if (run.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không tính lại được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        requireDraft(run, "Chỉ tính lại được chứng từ kết chuyển còn nháp.");
        run.replaceLines(compute(run.period(), run.accounts()));
        ClosingRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.closing:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        ClosingRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        requireDraft(run, "Chỉ xóa được chứng từ kết chuyển còn nháp.");
        runs.delete(run);
        runs.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm thứ tự tháng, dòng còn đúng với sổ cái, kiểm như lúc ghi sổ (tài khoản, kỳ đang mở) rồi chuyển sang chờ
     * duyệt.
     *
     * @throws BusinessException {@code CLOSING_STALE}, {@code CLOSING_INVALID}, các lỗi của sổ cái, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.closing:create')")
    @Transactional
    public ClosingRun submit(UUID id, @Nullable String comment) {
        ClosingRun run = loaded(find(id));
        boolean reversal = run.getReversalOfId() != null;
        if (!reversal) {
            requirePreviousClosedOut(run.period());
            requireFresh(run);
        }
        ledger.check(run.getOrgUnitId(), run.getDocDate(), ledgerLines(run), reversal);
        lifecycle.submit(run, comment);
        ClosingRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì kiểm lại thứ tự tháng và dòng dưới khóa, ghi bút toán và chuyển {@code POSTED} trong cùng
     * transaction. Duyệt phiếu đảo đòi đăng nhập hai lớp ở mỗi cấp (ADR 0023).
     *
     * @throws BusinessException {@code CONFLICT}, {@code CLOSING_STALE}, {@code CLOSING_INVALID}, các lỗi của khung chứng từ và của
     *     sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.closing:approve')")
    @Transactional
    public ClosingRun approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        ClosingRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        boolean reversal = run.getReversalOfId() != null;
        if (reversal) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(run, comment, exceptionReason);
        ClosingRun saved = runs.saveAndFlush(run);
        if (status == DocumentStatus.APPROVED) {
            // Thứ tự khóa: cây tài khoản, rồi khóa xếp hàng các chứng từ kết chuyển, rồi ghi sổ.
            // Cây tài khoản lấy độc quyền (ghi sổ thường chỉ lấy chia sẻ): không bút toán nào
            // ghi xen giữa lúc so lại số dư và lúc commit (như ADR 0040, mục 6).
            // Bước ghi sổ lấy lại khóa chia sẻ trong cùng phiên nên không tự chặn.
            locks.exclusive(AccountingLocks.ACCOUNT_TREE);
            locks.exclusive(RUN_LOCK);
            loaded(saved);
            if (!reversal) {
                requirePreviousClosedOut(saved.period());
                requireFresh(saved);
            }
            ledger.post(posting(saved));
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
    @PreAuthorize("hasAuthority('accounting.closing:approve')")
    @Transactional
    public ClosingRun returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        ClosingRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        lifecycle.returnToDraft(run, comment);
        ClosingRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của chứng từ đã ghi sổ: cùng dòng, ghi đúng ngày chứng từ gốc (cuối tháng) để số dư được trả về đúng tháng của
     * nó; {@code docDate} bỏ trống hoặc phải bằng ngày chứng từ gốc. Kỳ của ngày đó phải còn mở khi duyệt.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}, {@code CLOSING_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.closing:create')")
    @Transactional
    public ClosingRun reverse(UUID id, @Nullable LocalDate docDate, @Nullable String description) {
        ClosingRun original = runs.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ kết chuyển đã ghi sổ.");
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
                    AccountingErrorCode.CLOSING_INVALID,
                    "Phiếu đảo chứng từ kết chuyển phải ghi đúng ngày chứng từ gốc " + original.getDocDate() + ".");
        }
        locks.exclusive(RUN_LOCK);
        requireNoUnposted(original.period());
        String text = description == null || description.isBlank()
                ? "Đảo chứng từ kết chuyển " + original.getDocNo()
                : description.strip();
        ClosingRun saved = runs.saveAndFlush(ClosingRun.reversalOf(original, text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('accounting.closing:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Dòng của tháng theo số dư sổ cái đến cuối tháng; không có gì để kết chuyển thì báo lỗi. */
    private List<ClosingRunLine.Content> compute(YearMonth period, Closing.Accounts accounts) {
        List<ClosingRunLine.Content> lines = Closing.lines(balances.balances(period.atEndOfMonth()), accounts);
        if (!Closing.hasTransfer(lines)) {
            throw new BusinessException(
                    AccountingErrorCode.CLOSING_INVALID,
                    "Tháng " + period.getMonthValue() + "/" + period.getYear()
                            + " không còn số dư doanh thu, chi phí hay 911 nào để kết chuyển.");
        }
        return lines;
    }

    /** Dòng tính lại từ sổ cái phải đúng như trên chứng từ (cùng tài khoản, cùng số dư, cùng số chuyển). */
    private void requireFresh(ClosingRun run) {
        List<ClosingRunLine.Content> now =
                Closing.lines(balances.balances(run.period().atEndOfMonth()), run.accounts());
        List<ClosingRunLine.Content> recorded =
                run.sortedLines().stream().map(ClosingRunLine::content).toList();
        if (!sameContent(now, recorded)) {
            throw new BusinessException(
                    AccountingErrorCode.CLOSING_STALE,
                    "Số dư sổ cái cuối tháng đã đổi so với lúc tính chứng từ kết chuyển; tính lại rồi trình duyệt lại.",
                    List.of(new FieldViolation(
                            "lines",
                            "Lãi (lỗ) theo sổ cái hiện tại là "
                                    + Closing.netResult(now).toPlainString() + ", chứng từ ghi "
                                    + Closing.netResult(recorded).toPlainString() + ".")));
        }
    }

    private static boolean sameContent(List<ClosingRunLine.Content> a, List<ClosingRunLine.Content> b) {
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

    /** Mỗi tháng chỉ một chứng từ kết chuyển chưa ghi sổ (kể cả phiếu đảo). */
    private void requireNoUnposted(YearMonth period) {
        if (runs.countUnposted(period.getYear(), period.getMonthValue(), DocumentStatus.POSTED) > 0) {
            throw new BusinessException(
                    AccountingErrorCode.CLOSING_INVALID,
                    "Tháng " + period.getMonthValue() + "/" + period.getYear()
                            + " đang có chứng từ kết chuyển chưa ghi sổ; duyệt hoặc xóa chứng từ đó trước.");
        }
    }

    /**
     * Cuối tháng trước phải không còn số dư ở tài khoản kết chuyển: chứng từ của tháng này đọc số dư lũy kế, nên số dư bỏ sót của
     * tháng trước sẽ bị kết chuyển vào tháng này.
     */
    private void requirePreviousClosedOut(YearMonth period) {
        YearMonth previous = period.minusMonths(1);
        Map<String, BigDecimal> open = balances.balances(previous.atEndOfMonth());
        if (!open.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.CLOSING_INVALID,
                    "Cuối tháng " + previous.getMonthValue() + "/" + previous.getYear()
                            + " còn số dư chưa kết chuyển ở tài khoản " + String.join(", ", open.keySet())
                            + "; kết chuyển tháng đó trước.");
        }
    }

    /**
     * Dòng bút toán theo thứ tự dòng chứng từ: dòng có số chuyển dương (dư Nợ) thành Nợ tài khoản nhận / Có tài khoản kết chuyển, âm
     * thì ngược lại; dòng số chuyển 0 không sinh bút toán. Phiếu đảo đổi bên từng dòng.
     */
    private static List<LedgerLine> ledgerLines(ClosingRun run) {
        String text = run.getDescription();
        List<LedgerLine> lines = new ArrayList<>();
        for (ClosingRunLine line : run.sortedLines()) {
            BigDecimal amount = line.getAmount();
            if (amount.signum() > 0) {
                lines.add(new LedgerLine(line.getTargetAccount(), amount, BigDecimal.ZERO, text, null, null, null));
                lines.add(new LedgerLine(line.getAccountCode(), BigDecimal.ZERO, amount, text, null, null, null));
            } else if (amount.signum() < 0) {
                BigDecimal abs = amount.negate();
                lines.add(new LedgerLine(line.getAccountCode(), abs, BigDecimal.ZERO, text, null, null, null));
                lines.add(new LedgerLine(line.getTargetAccount(), BigDecimal.ZERO, abs, text, null, null, null));
            }
        }
        return run.getReversalOfId() != null
                ? lines.stream().map(LedgerLine::reversed).toList()
                : lines;
    }

    private LedgerPosting posting(ClosingRun run) {
        UUID reversalOfEntry = null;
        UUID original = run.getReversalOfId();
        if (original != null) {
            reversalOfEntry = ledger.entryOf(LedgerSource.CLOSING, ClosingRun.DOCUMENT_TYPE, original)
                    .orElseThrow(() -> new IllegalStateException(
                            "Chứng từ kết chuyển gốc " + original + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                run.getOrgUnitId(),
                run.getDocDate(),
                LedgerSource.CLOSING,
                ClosingRun.DOCUMENT_TYPE,
                run.requireId(),
                run.getDocNo(),
                null,
                reversalOfEntry,
                run.getDescription(),
                ledgerLines(run));
    }

    /** Ba tài khoản nhận: bỏ trống là mặc định, chọn thì phải là tài khoản đó hoặc tài khoản chi tiết dưới nó. */
    private static Closing.Accounts accounts(
            @Nullable String revenue, @Nullable String result, @Nullable String retained) {
        List<FieldViolation> violations = new ArrayList<>();
        String r = account("revenueAccount", revenue, DEFAULT_ACCOUNTS.revenue(), violations);
        String s = account("resultAccount", result, DEFAULT_ACCOUNTS.result(), violations);
        String t = account("retainedAccount", retained, DEFAULT_ACCOUNTS.retained(), violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Tài khoản nhận không hợp lệ.", violations);
        }
        return new Closing.Accounts(r, s, t);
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
                    "Tháng kết chuyển không hợp lệ.",
                    List.of(new FieldViolation("month", "Tháng từ 1 đến 12, năm từ 2000 đến 2999.")));
        }
        return YearMonth.of(year, month);
    }

    private static void requireDraft(ClosingRun run, String message) {
        if (run.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    private ClosingRun find(UUID id) {
        return runs.findById(id).orElseThrow(() -> notFound(id));
    }

    private static ClosingRun loaded(ClosingRun run) {
        run.sortedLines();
        return run;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ kết chuyển " + id);
    }
}
