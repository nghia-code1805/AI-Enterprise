package vn.mep.accounting.internal.tax;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
 * Chứng từ thuế thu nhập doanh nghiệp (ADR 0071): lập, sửa phần nhập tay, tính lại, xóa nháp, trình và đảo ({@code accounting.income-tax:create}),
 * duyệt và trả về ({@code :approve}), xem ({@code :read}). Hệ thống tính thuế lũy kế từ đầu năm và ghi phần chênh so với các chứng từ trước. Số lấy từ
 * sổ phải còn đúng lúc trình và mỗi lần duyệt; duyệt đủ cấp thì ghi sổ cùng transaction, số ghi bằng 0 thì không có bút toán.
 */
@Service
public class IncomeTaxRunService {

    static final String TOPIC = "acc.income_tax_run";

    static final String EXPENSE_PREFIX = "82111";
    static final String PAYABLE_PREFIX = "3334";

    /** Khóa advisory theo tenant: lập, đảo và ghi sổ chứng từ thuế xếp hàng. */
    private static final String TAX_LOCK = "acc.income_tax_run";

    private final IncomeTaxRunRepository runs;
    private final IncomeTaxLedgerReader reader;
    private final TaxLosses losses;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final StepUp stepUp;

    IncomeTaxRunService(
            IncomeTaxRunRepository runs,
            IncomeTaxLedgerReader reader,
            TaxLosses losses,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            StepUp stepUp) {
        this.runs = runs;
        this.reader = reader;
        this.losses = losses;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.platform = platform;
        this.stepUp = stepUp;
    }

    /** Chứng từ kèm các điều nên xem lại, không chặn. */
    record Loaded(IncomeTaxRun run, List<String> warnings) {}

    /** Hai tài khoản và diễn giải; trống thì dùng mặc định. */
    record Header(
            @Nullable String expenseAccount,
            @Nullable String payableAccount,
            @Nullable String description) {}

    /** Chứng từ của một năm, lọc theo trạng thái nếu có. */
    @PreAuthorize("hasAuthority('accounting.income-tax:read')")
    @Transactional(readOnly = true)
    public Page<IncomeTaxRun> page(int year, @Nullable DocumentStatus status, Pageable pageable) {
        return status == null
                ? runs.findByFiscalYear(year, pageable)
                : runs.findByFiscalYearAndStatus(year, status, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.income-tax:read')")
    @Transactional(readOnly = true)
    public Loaded get(UUID id) {
        return loaded(find(id));
    }

    /**
     * Lập chứng từ nháp cho quý {@code quarter}, trống là cả năm. Phần không gửi chép từ chứng từ trước trong năm.
     *
     * @throws BusinessException {@code VALIDATION}, {@code INCOME_TAX_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.income-tax:create')")
    @Transactional
    public Loaded create(UUID orgUnitId, int year, @Nullable Integer quarter, Header header, IncomeTaxInputs inputs) {
        IncomeTaxInputs clean = inputs.checked();
        IncomeTaxRun run = new IncomeTaxRun(orgUnitId, year, quarter);
        describe(run, header);
        locks.exclusive(TAX_LOCK);
        requireNoUnposted(year);
        List<IncomeTaxRun> effective = runs.findEffective(year, year);
        IncomeTaxRun previous = effective.isEmpty() ? null : effective.getLast();
        if (previous != null && previous.periodOrder() > run.periodOrder()) {
            throw invalid("Năm " + year + " đã ghi sổ chứng từ " + previous.getDocNo() + " của " + period(previous)
                    + "; không lập chứng từ cho " + period(run) + " nữa. Lập chứng từ mới cho " + period(previous)
                    + ": số tính lũy kế nên đã gồm phần thay đổi của kỳ trước.");
        }
        IncomeTax.Ledger now = reader.read(year, run.getDocDate());
        apply(run, clean.resolve(previous == null ? null : previous.inputs(), now), now);
        return saved(run);
    }

    /** Thay phần nhập tay của chứng từ nháp và lấy lại số từ sổ. */
    @PreAuthorize("hasAuthority('accounting.income-tax:create')")
    @Transactional
    public Loaded update(UUID id, long expectedVersion, Header header, IncomeTaxInputs inputs) {
        IncomeTaxInputs clean = inputs.checked();
        IncomeTaxRun run = editable(id, expectedVersion);
        describe(run, header);
        IncomeTax.Ledger now = reader.read(run.getFiscalYear(), run.getDocDate());
        apply(run, clean.resolve(null, now), now);
        return saved(run);
    }

    /** Lấy lại số từ sổ, giữ phần nhập tay. */
    @PreAuthorize("hasAuthority('accounting.income-tax:create')")
    @Transactional
    public Loaded recalculate(UUID id, long expectedVersion) {
        IncomeTaxRun run = editable(id, expectedVersion);
        apply(run, run.inputs(), reader.read(run.getFiscalYear(), run.getDocDate()));
        return saved(run);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.income-tax:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        IncomeTaxRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        requireDraft(run, "Chỉ xóa được chứng từ còn nháp.");
        runs.delete(run);
        runs.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** @throws BusinessException {@code INCOME_TAX_STALE}, {@code INCOME_TAX_INVALID}, các lỗi của sổ cái */
    @PreAuthorize("hasAuthority('accounting.income-tax:create')")
    @Transactional
    public Loaded submit(UUID id, @Nullable String comment) {
        IncomeTaxRun run = find(id);
        requireFresh(run);
        if (run.getAmount().signum() != 0) {
            ledger.check(run.getOrgUnitId(), run.getDocDate(), ledgerLines(run), run.getReversalOfId() != null);
        }
        lifecycle.submit(run, comment);
        return saved(run);
    }

    /**
     * Duyệt một cấp; đủ cấp thì ghi sổ cùng transaction. Duyệt phiếu đảo đòi đăng nhập hai lớp ở mỗi cấp.
     *
     * @throws BusinessException {@code CONFLICT}, {@code INCOME_TAX_STALE}, {@code INCOME_TAX_INVALID}, các lỗi của khung chứng từ và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.income-tax:approve')")
    @Transactional
    public Loaded approve(UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        IncomeTaxRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        if (run.getReversalOfId() != null) {
            stepUp.require();
        }
        boolean last = lifecycle.approve(run, comment, exceptionReason) == DocumentStatus.APPROVED;
        IncomeTaxRun approved = runs.saveAndFlush(run);
        if (last) {
            // Độc quyền: không bút toán nào ghi xen giữa lúc so lại số và lúc commit (như ADR 0042).
            locks.exclusive(AccountingLocks.ACCOUNT_TREE);
            locks.exclusive(TAX_LOCK);
        }
        requireFresh(approved);
        if (last) {
            if (approved.getAmount().signum() != 0) {
                ledger.post(posting(approved));
            }
            lifecycle.markPosted(approved);
        }
        return saved(approved);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.income-tax:approve')")
    @Transactional
    public Loaded returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        IncomeTaxRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        lifecycle.returnToDraft(run, comment);
        return saved(run);
    }

    /**
     * Lập phiếu đảo nháp cùng ngày; chỉ cho chứng từ còn hiệu lực ghi sổ sau cùng của năm, vì chứng từ sau đã tính trên số của nó.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}, {@code INCOME_TAX_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.income-tax:create')")
    @Transactional
    public Loaded reverse(UUID id, @Nullable String description) {
        IncomeTaxRun original = runs.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ đã ghi sổ.");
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
        locks.exclusive(TAX_LOCK);
        requireNoUnposted(original.getFiscalYear());
        IncomeTaxRun latest = runs.findEffective(original.getFiscalYear(), original.getFiscalYear())
                .getLast();
        if (!latest.requireId().equals(id)) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE,
                    "Chỉ đảo được chứng từ thuế ghi sổ sau cùng của năm; đảo chứng từ " + latest.getDocNo()
                            + " trước, hoặc lập chứng từ mới để ghi phần chênh.");
        }
        String text = description == null || description.isBlank()
                ? "Đảo chứng từ thuế thu nhập doanh nghiệp " + original.getDocNo()
                : description.strip();
        return saved(IncomeTaxRun.reversalOf(original, text));
    }

    @PreAuthorize("hasAuthority('accounting.income-tax:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    private IncomeTaxRun editable(UUID id, long expectedVersion) {
        IncomeTaxRun run = runs.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc một lần.
        ETags.requireVersion(run, expectedVersion + 1);
        if (run.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa, không tính lại được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        requireDraft(run, "Chỉ sửa và tính lại được chứng từ còn nháp.");
        return run;
    }

    private void describe(IncomeTaxRun run, Header header) {
        List<FieldViolation> violations = new ArrayList<>();
        String expense = account("expenseAccount", header.expenseAccount(), EXPENSE_PREFIX, violations);
        String payable = account("payableAccount", header.payableAccount(), PAYABLE_PREFIX, violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Tài khoản không hợp lệ.", violations);
        }
        String text = header.description();
        run.describe(
                expense,
                payable,
                text == null || text.isBlank() ? "Thuế thu nhập doanh nghiệp " + period(run) : text.strip());
    }

    private void apply(IncomeTaxRun run, IncomeTax.Inputs inputs, IncomeTax.Ledger now) {
        requireValid(run, inputs, now);
        run.apply(inputs, now);
    }

    /** Mọi lý do một lần ở {@code errors[]}. */
    private void requireValid(IncomeTaxRun run, IncomeTax.Inputs inputs, IncomeTax.Ledger now) {
        List<FieldViolation> problems = new ArrayList<>();
        BigDecimal suggested = now.suggestedRate();
        if (inputs.rateReason() == null
                && (suggested == null || inputs.taxRate().compareTo(suggested) != 0)) {
            problems.add(new FieldViolation(
                    "rateReason",
                    suggested == null
                            ? "Nêu lý do chọn thuế suất vì sổ cái không đủ số liệu để gợi ý."
                            : "Nêu lý do vì thuế suất khác mức gợi ý "
                                    + suggested.stripTrailingZeros().toPlainString() + "%."));
        }
        if (inputs.reductionPercent().signum() != 0 && inputs.reductionReason() == null) {
            problems.add(new FieldViolation("reductionReason", "Nêu căn cứ giảm thuế."));
        }
        if (inputs.bookedOutside().signum() != 0 && inputs.bookedOutsideReason() == null) {
            problems.add(new FieldViolation("bookedOutsideReason", "Nêu lý do nhập số thuế đã ghi ngoài chứng từ."));
        }
        if (inputs.priorProfit().signum() != 0) {
            if (inputs.priorProfitReason() == null) {
                problems.add(new FieldViolation("priorProfitReason", "Nêu lý do nhập lợi nhuận ngoài hệ thống."));
            }
            if (reader.midYearOpening(run.getFiscalYear(), run.getDocDate()).isEmpty()) {
                problems.add(new FieldViolation(
                        "priorProfit", "Chỉ nhập khi bắt đầu dùng hệ thống giữa năm " + run.getFiscalYear() + "."));
            }
        }
        lossProblems(run, inputs, now, problems);
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.INCOME_TAX_INVALID, "Chứng từ thuế còn chỗ phải sửa.", problems);
        }
    }

    private void lossProblems(
            IncomeTaxRun run, IncomeTax.Inputs inputs, IncomeTax.Ledger now, List<FieldViolation> problems) {
        BigDecimal total = IncomeTax.total(inputs.items(), IncomeTaxItemKind.LOSS);
        if (total.signum() == 0) {
            return;
        }
        int carry = losses.carryYears(run.getDocDate());
        for (int i = 0; i < inputs.items().size(); i++) {
            Integer lossYear = inputs.items().get(i).lossYear();
            if (lossYear == null) {
                continue;
            }
            if (lossYear >= run.getFiscalYear()) {
                problems.add(new FieldViolation(
                        "items[" + i + "].lossYear", "Phải là năm trước năm " + run.getFiscalYear() + "."));
            } else if (lossYear + carry < run.getFiscalYear()) {
                problems.add(new FieldViolation(
                        "items[" + i + "].lossYear",
                        "Lỗ năm " + lossYear + " chỉ được chuyển tới hết năm " + (lossYear + carry) + "."));
            }
        }
        BigDecimal max = IncomeTax.maxLoss(inputs, now);
        if (total.compareTo(max) > 0) {
            problems.add(new FieldViolation(
                    "items",
                    "Tổng lỗ được chuyển " + total.toPlainString() + " vượt thu nhập trước khi trừ lỗ; tối đa "
                            + max.toPlainString() + "."));
        }
    }

    /** Phiếu đảo chỉ cần sổ cái nhận được; chứng từ thường phải còn đúng số của sổ và của các chứng từ trước. */
    private void requireFresh(IncomeTaxRun run) {
        if (run.getReversalOfId() != null) {
            return;
        }
        IncomeTax.Ledger recorded = run.ledger();
        IncomeTax.Ledger now = reader.read(run.getFiscalYear(), run.getDocDate());
        List<FieldViolation> changed = new ArrayList<>();
        compare("ledgerProfit", "Lợi nhuận trước thuế trên sổ", recorded.profit(), now.profit(), changed);
        compare("bookedTax", "Số thuế đã ghi trong năm", recorded.bookedTax(), now.bookedTax(), changed);
        compare(
                "outsideExpense",
                "Phát sinh 82111 ngoài chứng từ thuế",
                recorded.outsideExpense(),
                now.outsideExpense(),
                changed);
        compare("suggestedRate", "Thuế suất gợi ý", recorded.suggestedRate(), now.suggestedRate(), changed);
        if (!changed.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.INCOME_TAX_STALE,
                    "Số lấy từ sổ đã đổi so với lúc tính chứng từ; tính lại rồi trình duyệt lại.",
                    changed);
        }
        requireValid(run, run.inputs(), now);
    }

    private static void compare(
            String field,
            String name,
            @Nullable BigDecimal recorded,
            @Nullable BigDecimal now,
            List<FieldViolation> changed) {
        boolean same = recorded == null || now == null ? recorded == now : recorded.compareTo(now) == 0;
        if (!same) {
            changed.add(new FieldViolation(
                    field, name + ": chứng từ ghi " + text(recorded) + ", hiện nay là " + text(now) + "."));
        }
    }

    private static String text(@Nullable BigDecimal value) {
        return value == null ? "không có" : value.stripTrailingZeros().toPlainString();
    }

    /** Mỗi năm chỉ một chứng từ chưa ghi sổ (kể cả phiếu đảo), để hai chứng từ không cùng trừ một số đã ghi. */
    private void requireNoUnposted(int year) {
        if (runs.countByFiscalYearAndStatusNot(year, DocumentStatus.POSTED) > 0) {
            throw invalid(
                    "Năm " + year + " đang có chứng từ thuế thu nhập doanh nghiệp chưa ghi sổ; duyệt hoặc xóa chứng"
                            + " từ đó trước.");
        }
    }

    /** Thuế tăng: Nợ 82111 / Có 3334. Thuế giảm: Nợ 3334 / Có 82111. Phiếu đảo đổi bên từng dòng. */
    private static List<LedgerLine> ledgerLines(IncomeTaxRun run) {
        String text = run.getDescription();
        BigDecimal amount = run.getAmount().abs();
        boolean increase = run.getAmount().signum() > 0;
        String debit = increase ? run.getExpenseAccount() : run.getPayableAccount();
        String credit = increase ? run.getPayableAccount() : run.getExpenseAccount();
        List<LedgerLine> lines = List.of(
                new LedgerLine(debit, amount, BigDecimal.ZERO, text, null, null, null),
                new LedgerLine(credit, BigDecimal.ZERO, amount, text, null, null, null));
        return run.getReversalOfId() != null
                ? lines.stream().map(LedgerLine::reversed).toList()
                : lines;
    }

    private LedgerPosting posting(IncomeTaxRun run) {
        UUID reversalOfEntry = null;
        UUID original = run.getReversalOfId();
        if (original != null) {
            reversalOfEntry = ledger.entryOf(LedgerSource.MANUAL, IncomeTaxRun.DOCUMENT_TYPE, original)
                    .orElseThrow(() -> new IllegalStateException(
                            "Chứng từ thuế gốc " + original + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                run.getOrgUnitId(),
                run.getDocDate(),
                LedgerSource.MANUAL,
                IncomeTaxRun.DOCUMENT_TYPE,
                run.requireId(),
                run.getDocNo(),
                null,
                reversalOfEntry,
                run.getDescription(),
                ledgerLines(run));
    }

    private static String account(
            String field, @Nullable String account, String prefix, List<FieldViolation> violations) {
        if (account == null || account.isBlank()) {
            return prefix;
        }
        String code = account.strip().toUpperCase(Locale.ROOT);
        if (!code.startsWith(prefix) || code.length() > 20) {
            violations.add(new FieldViolation(field, "Số hiệu phải bắt đầu bằng " + prefix + ", tối đa 20 ký tự."));
        }
        return code;
    }

    private static String period(IncomeTaxRun run) {
        return run.getQuarter() == null
                ? "năm " + run.getFiscalYear()
                : "quý " + run.getQuarter() + "/" + run.getFiscalYear();
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(AccountingErrorCode.INCOME_TAX_INVALID, detail);
    }

    private static void requireDraft(IncomeTaxRun run, String message) {
        if (run.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    private Loaded saved(IncomeTaxRun run) {
        IncomeTaxRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private Loaded loaded(IncomeTaxRun run) {
        run.sortedItems();
        if (run.getReversalOfId() != null) {
            return new Loaded(run, List.of());
        }
        List<String> warnings = new ArrayList<>(losses.warnings(run));
        BigDecimal outside = run.ledger().outsideExpense();
        if (outside.signum() != 0 && run.inputs().bookedOutside().signum() == 0) {
            warnings.add("Tài khoản 82111 có phát sinh " + outside.toPlainString()
                    + " đồng ngoài chứng từ thuế; nếu là thuế của năm nay thì nhập vào số đã ghi ngoài chứng từ.");
        }
        return new Loaded(run, List.copyOf(warnings));
    }

    private IncomeTaxRun find(UUID id) {
        return runs.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ thuế " + id);
    }
}
