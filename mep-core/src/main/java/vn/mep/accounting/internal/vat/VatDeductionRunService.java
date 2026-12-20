package vn.mep.accounting.internal.vat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
 * Chứng từ khấu trừ thuế GTGT ACC-VAT (ADR 0040): lập cho một tháng (hệ thống tính dòng từ số dư sổ cái, người dùng không nhập số),
 * tính lại, xóa nháp, trình và đảo ({@code accounting.vat-deduction:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Mỗi tháng một chứng từ còn hiệu lực. Số khấu trừ tính theo số dư <b>lũy kế</b> đến cuối tháng nên chứng từ của tháng trước
 *       không được lập, trình, duyệt hay đảo khi tháng sau đã có chứng từ còn hiệu lực ({@code VAT_DEDUCTION_INVALID}); nếu không,
 *       hai chứng từ cùng khấu trừ một khoản.</li>
 *   <li>Lúc trình và duyệt, số khấu trừ tính lại từ sổ cái phải đúng như trên chứng từ, nếu không là
 *       {@code VAT_DEDUCTION_STALE} (có bút toán 133 hay 33311 mới, hoặc chứng từ khác đã ghi sổ trước): tính lại rồi trình lại.</li>
 *   <li>Duyệt đủ cấp thì cùng transaction ghi bút toán {@code MANUAL} (Nợ 33311 / Có 133) rồi {@code POSTED}. Duyệt <b>phiếu đảo</b>
 *       đòi đăng nhập hai lớp như phiếu kế toán (ADR 0023).</li>
 * </ul>
 */
@Service
public class VatDeductionRunService {

    static final String TOPIC = "acc.vat_deduction_run";

    /** Khóa advisory theo tenant: lập và duyệt chứng từ khấu trừ xếp hàng để thứ tự các tháng không bị đảo lộn. */
    private static final String RUN_LOCK = "acc.vat_deduction_run";

    private final VatDeductionRunRepository runs;
    private final VatBalanceReader balances;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;
    private final StepUp stepUp;

    VatDeductionRunService(
            VatDeductionRunRepository runs,
            VatBalanceReader balances,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            Clock clock,
            StepUp stepUp) {
        this.runs = runs;
        this.balances = balances;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
        this.stepUp = stepUp;
    }

    /**
     * Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.vat-deduction:read')")
    @Transactional(readOnly = true)
    public Page<VatDeductionRun> page(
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

    @PreAuthorize("hasAuthority('accounting.vat-deduction:read')")
    @Transactional(readOnly = true)
    public VatDeductionRun get(UUID id) {
        return loaded(find(id));
    }

    /**
     * Lập chứng từ nháp cho tháng {@code year}/{@code month}: tính số khấu trừ từ số dư sổ cái đến cuối tháng.
     *
     * @throws BusinessException {@code VALIDATION}, {@code VAT_DEDUCTION_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.vat-deduction:create')")
    @Transactional
    public VatDeductionRun create(UUID orgUnitId, int year, int month, @Nullable String description) {
        YearMonth period = period(year, month);
        locks.exclusive(RUN_LOCK);
        if (runs.countEffective(year, month, DocumentStatus.POSTED) > 0) {
            throw new BusinessException(
                    AccountingErrorCode.VAT_DEDUCTION_INVALID,
                    "Tháng " + month + "/" + year
                            + " đã có chứng từ khấu trừ thuế GTGT còn hiệu lực; đảo chứng từ cũ nếu cần tính lại.");
        }
        requireNoLaterRun(period);
        String text = description == null || description.isBlank()
                ? "Khấu trừ thuế GTGT tháng " + month + "/" + year
                : description.strip();
        VatDeductionRun saved = runs.saveAndFlush(new VatDeductionRun(orgUnitId, period, text, compute(period)));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Tính lại dòng của chứng từ nháp theo số dư sổ cái hiện tại (sau khi có bút toán mới hoặc chứng từ bị báo
     * {@code VAT_DEDUCTION_STALE}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VAT_DEDUCTION_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.vat-deduction:create')")
    @Transactional
    public VatDeductionRun recalculate(UUID id, long expectedVersion) {
        VatDeductionRun run = runs.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(run, expectedVersion + 1);
        if (run.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không tính lại được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        requireDraft(run, "Chỉ tính lại được chứng từ khấu trừ thuế GTGT còn nháp.");
        run.replaceLines(compute(run.period()));
        VatDeductionRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.vat-deduction:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        VatDeductionRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        requireDraft(run, "Chỉ xóa được chứng từ khấu trừ thuế GTGT còn nháp.");
        runs.delete(run);
        runs.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm số khấu trừ còn đúng với sổ cái, kiểm như lúc ghi sổ (tài khoản, kỳ đang mở) rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException {@code VAT_DEDUCTION_STALE}, {@code VAT_DEDUCTION_INVALID}, các lỗi của sổ cái,
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.vat-deduction:create')")
    @Transactional
    public VatDeductionRun submit(UUID id, @Nullable String comment) {
        VatDeductionRun run = loaded(find(id));
        requireNoLaterRun(run.period());
        if (run.getReversalOfId() == null) {
            requireFresh(run);
        }
        ledger.check(run.getOrgUnitId(), run.getDocDate(), ledgerLines(run), run.getReversalOfId() != null);
        lifecycle.submit(run, comment);
        VatDeductionRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì kiểm lại thứ tự tháng và số khấu trừ dưới khóa, ghi bút toán và chuyển {@code POSTED} trong cùng
     * transaction. Duyệt phiếu đảo đòi đăng nhập hai lớp ở mỗi cấp (ADR 0023).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VAT_DEDUCTION_STALE}, {@code VAT_DEDUCTION_INVALID}, các lỗi của khung
     *     chứng từ và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.vat-deduction:approve')")
    @Transactional
    public VatDeductionRun approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        VatDeductionRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        boolean reversal = run.getReversalOfId() != null;
        if (reversal) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(run, comment, exceptionReason);
        VatDeductionRun saved = runs.saveAndFlush(run);
        if (status == DocumentStatus.APPROVED) {
            // Thứ tự khóa của AccountingLocks: cây tài khoản trước, rồi khóa xếp hàng các chứng từ khấu trừ, rồi ghi
            // sổ. Cây
            // tài khoản lấy độc quyền (ghi sổ thường chỉ lấy chia sẻ): bút toán 133, 33311 ghi xen giữa lúc so lại số
            // dư và lúc
            // commit sẽ làm số khấu trừ vượt số dư thật, nên ghi sổ phải chờ duyệt xong (ADR 0040, mục 6). Bước ghi sổ
            // bên dưới
            // lấy lại khóa chia sẻ trong cùng phiên, không tự chặn.
            locks.exclusive(AccountingLocks.ACCOUNT_TREE);
            locks.exclusive(RUN_LOCK);
            loaded(saved);
            requireNoLaterRun(saved.period());
            if (!reversal) {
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
    @PreAuthorize("hasAuthority('accounting.vat-deduction:approve')")
    @Transactional
    public VatDeductionRun returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        VatDeductionRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        lifecycle.returnToDraft(run, comment);
        VatDeductionRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của chứng từ đã ghi sổ: cùng dòng, ghi đúng ngày chứng từ gốc (cuối tháng) để số dư sổ cái của tháng đó không
     * bị khấu trừ hai lần giữa ngày đó và ngày đảo; {@code docDate} bỏ trống hoặc phải bằng ngày chứng từ gốc. Chỉ đảo được khi các
     * tháng sau không còn chứng từ khấu trừ còn hiệu lực, nên đảo theo thứ tự ngược, và kỳ của ngày đó phải còn mở khi duyệt.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}, {@code VAT_DEDUCTION_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.vat-deduction:create')")
    @Transactional
    public VatDeductionRun reverse(UUID id, @Nullable LocalDate docDate, @Nullable String description) {
        VatDeductionRun original = runs.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ khấu trừ thuế GTGT đã ghi sổ.");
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
                    AccountingErrorCode.VAT_DEDUCTION_INVALID,
                    "Phiếu đảo chứng từ khấu trừ thuế GTGT phải ghi đúng ngày chứng từ gốc " + original.getDocDate()
                            + ".");
        }
        locks.exclusive(RUN_LOCK);
        requireNoLaterRun(original.period());
        String text = description == null || description.isBlank()
                ? "Đảo chứng từ khấu trừ thuế GTGT " + original.getDocNo()
                : description.strip();
        VatDeductionRun saved = runs.saveAndFlush(VatDeductionRun.reversalOf(original, original.getDocDate(), text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('accounting.vat-deduction:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Các cặp khấu trừ của tháng theo số dư sổ cái đến cuối tháng; không có gì để khấu trừ thì báo lỗi. */
    private List<VatDeductionRunLine.Content> compute(YearMonth period) {
        List<VatDeductionRunLine.Content> pairs = VatDeduction.pairs(balances.balances(period.atEndOfMonth()));
        if (pairs.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.VAT_DEDUCTION_INVALID,
                    "Tháng " + period.getMonthValue() + "/" + period.getYear()
                            + " không có thuế GTGT được khấu trừ (dư Nợ 133) hoặc thuế GTGT đầu ra (dư Có 33311) để khấu trừ.");
        }
        return pairs;
    }

    /** Số khấu trừ tính lại từ sổ cái phải đúng như trên chứng từ (cùng cặp tài khoản, cùng số tiền). */
    private void requireFresh(VatDeductionRun run) {
        List<VatDeductionRunLine.Content> now =
                VatDeduction.pairs(balances.balances(run.period().atEndOfMonth()));
        List<VatDeductionRunLine.Content> recorded =
                run.sortedLines().stream().map(VatDeductionRunLine::content).toList();
        if (!sameContent(now, recorded)) {
            throw new BusinessException(
                    AccountingErrorCode.VAT_DEDUCTION_STALE,
                    "Số dư thuế GTGT của sổ cái đã đổi so với lúc tính chứng từ khấu trừ; tính lại rồi trình duyệt lại.",
                    List.of(new FieldViolation(
                            "lines",
                            "Số khấu trừ theo sổ cái hiện tại là " + total(now).toPlainString() + ", chứng từ ghi "
                                    + total(recorded).toPlainString() + ".")));
        }
    }

    private static boolean sameContent(List<VatDeductionRunLine.Content> a, List<VatDeductionRunLine.Content> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            VatDeductionRunLine.Content x = a.get(i);
            VatDeductionRunLine.Content y = b.get(i);
            if (!x.outputAccount().equals(y.outputAccount())
                    || !x.inputAccount().equals(y.inputAccount())
                    || x.amount().compareTo(y.amount()) != 0) {
                return false;
            }
        }
        return true;
    }

    private static BigDecimal total(List<VatDeductionRunLine.Content> contents) {
        return contents.stream().map(VatDeductionRunLine.Content::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Khấu trừ theo số dư lũy kế: không lập, duyệt hay đảo chứng từ của một tháng khi tháng sau đã có chứng từ còn hiệu lực. */
    private void requireNoLaterRun(YearMonth period) {
        if (runs.countEffectiveAfter(period.getYear(), period.getMonthValue(), DocumentStatus.POSTED) > 0) {
            throw new BusinessException(
                    AccountingErrorCode.VAT_DEDUCTION_INVALID,
                    "Đã có chứng từ khấu trừ thuế GTGT còn hiệu lực ở tháng sau tháng " + period.getMonthValue() + "/"
                            + period.getYear() + "; đảo hoặc xóa chúng trước (khấu trừ tính theo số dư lũy kế).");
        }
    }

    /**
     * Dòng bút toán theo thứ tự cố định: Nợ 33311 gộp theo tài khoản, rồi Có 133 gộp theo tài khoản; phiếu đảo đổi bên. Cách gộp giống
     * nhau ở chứng từ gốc và phiếu đảo nên bút toán đảo là ảnh đổi bên đúng của bút toán gốc.
     */
    private static List<LedgerLine> ledgerLines(VatDeductionRun run) {
        Map<String, BigDecimal> output = new TreeMap<>();
        Map<String, BigDecimal> input = new TreeMap<>();
        for (VatDeductionRunLine line : run.sortedLines()) {
            output.merge(line.getOutputAccount(), line.getAmount(), BigDecimal::add);
            input.merge(line.getInputAccount(), line.getAmount(), BigDecimal::add);
        }
        String text = run.getDescription();
        List<LedgerLine> lines = new ArrayList<>();
        output.forEach((account, amount) ->
                lines.add(new LedgerLine(account, amount, BigDecimal.ZERO, text, null, null, null)));
        input.forEach((account, amount) ->
                lines.add(new LedgerLine(account, BigDecimal.ZERO, amount, text, null, null, null)));
        return run.getReversalOfId() != null
                ? lines.stream().map(LedgerLine::reversed).toList()
                : lines;
    }

    private LedgerPosting posting(VatDeductionRun run) {
        UUID reversalOfEntry = null;
        UUID original = run.getReversalOfId();
        if (original != null) {
            reversalOfEntry = ledger.manualEntryOf(VatDeductionRun.DOCUMENT_TYPE, original)
                    .orElseThrow(() -> new IllegalStateException(
                            "Chứng từ khấu trừ gốc " + original + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                run.getOrgUnitId(),
                run.getDocDate(),
                LedgerSource.MANUAL,
                VatDeductionRun.DOCUMENT_TYPE,
                run.requireId(),
                run.getDocNo(),
                null,
                reversalOfEntry,
                run.getDescription(),
                ledgerLines(run));
    }

    private static YearMonth period(int year, int month) {
        if (year < 2000 || year > 2999 || month < 1 || month > 12) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Tháng khấu trừ không hợp lệ.",
                    List.of(new FieldViolation("month", "Tháng từ 1 đến 12, năm từ 2000 đến 2999.")));
        }
        return YearMonth.of(year, month);
    }

    private static void requireDraft(VatDeductionRun run, String message) {
        if (run.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    private VatDeductionRun find(UUID id) {
        return runs.findById(id).orElseThrow(() -> notFound(id));
    }

    private static VatDeductionRun loaded(VatDeductionRun run) {
        run.sortedLines();
        return run;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ khấu trừ thuế GTGT " + id);
    }
}
