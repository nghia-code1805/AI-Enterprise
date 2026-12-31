package vn.mep.finance.internal.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.finance.internal.OpenDebtView;
import vn.mep.finance.internal.SettledItemView;
import vn.mep.hr.ContributionAmounts;
import vn.mep.hr.SalaryPayable;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Phiếu chi ({@code /api/payments}): trả nhà cung cấp FIN-PAY (ADR 0036), trả khách hàng FIN-CUS-REF (ADR 0069), trả lương, bảo hiểm, thuế TNCN FIN-SAL (ADR 0059), nộp thuế FIN-TAX (ADR 0071). Quyền kiểm ở {@link PaymentService}; sửa, xóa, duyệt và
 * trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(PaymentController.BASE_PATH)
public class PaymentController {

    static final String BASE_PATH = "/api/payments";

    private final PaymentService service;

    private final PaymentPrint print;

    PaymentController(PaymentService service, PaymentPrint print) {
        this.service = service;
        this.print = print;
    }

    /** Phiếu có ngày trong {@code [from, to]}, không kèm dòng; {@code settleDocId} là phiếu có dòng đóng chứng từ đó. */
    @GetMapping
    public PageResult<PaymentSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable PaymentKind kind,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID supplierId,
            @RequestParam(required = false) @Nullable UUID cashAccountId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID settleDocId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new PaymentService.Filter(
                                q, status, kind, supplierId, customerId, cashAccountId, orgUnitId, settleDocId),
                        pageQuery.toPageable()))
                .map(PaymentController::summary);
    }

    /** Lập phiếu nháp: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<PaymentView> create(@Valid @RequestBody PaymentWriteRequest request) {
        Payment payment = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + payment.requireId()))
                .eTag(ETags.of(payment))
                .body(view(payment));
    }

    @GetMapping("/{id}")
    public ResponseEntity<PaymentView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa phiếu nháp: thay phần đầu và cả bộ dòng. */
    @PutMapping("/{id}")
    public ResponseEntity<PaymentView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PaymentWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), content(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<PaymentView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable PaymentCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì phiếu được cấp số và sự kiện FIN-PAY được phát cho bộ hạch toán. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<PaymentView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable PaymentApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả phiếu về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<PaymentView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable PaymentCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của phiếu đã ghi sổ (ADR 0067): 201 kèm {@code Location} và {@code ETag} của phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<PaymentView> reverse(
            @PathVariable UUID id, @Valid @RequestBody PaymentReverseRequest request) {
        Payment reversal = service.reverse(id, request.docDate(), request.reason());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    /** Đợt chi lương và tạm ứng đang chờ chi, chỉ số tổng. */
    @GetMapping("/payables")
    public List<SalaryPayable> payables() {
        return service.openPayables();
    }

    /** Từng khoản doanh nghiệp đang nợ khách hàng và số còn trả lại được. */
    @GetMapping("/customer-credits")
    public List<OpenDebtView> customerCredits(@RequestParam UUID customerId) {
        return OpenDebtView.of(service.customerCredits(customerId));
    }

    /** Từng khoản doanh nghiệp đang nợ nhà cung cấp và số còn trả được. */
    @GetMapping("/open-debts")
    public List<OpenDebtView> openDebts(@RequestParam UUID supplierId) {
        return OpenDebtView.of(service.openDebts(supplierId));
    }

    /** Bản in theo mẫu 02-TT, chỉ cho phiếu chi tiền mặt. */
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        return print.pdf(id).toResponse();
    }

    /** Số thuế còn phải nộp tới hết kỳ {@code period} ({@code 2026-06}, {@code 2026-Q2} hoặc {@code 2026}), cả doanh nghiệp. */
    @GetMapping("/tax-dues")
    public TaxDuesView taxDues(@RequestParam String period) {
        TaxPaymentRules.Dues dues = service.taxDues(period);
        return new TaxDuesView(
                dues.period().code(),
                dues.period().end(),
                dues.dues().stream()
                        .map(due -> new TaxDueView(
                                due.taxType(),
                                due.accountCode(),
                                due.dueAmount(),
                                due.heldAmount(),
                                due.availableAmount()))
                        .toList(),
                dues.undeductedVat());
    }

    /** Khoản phải trả của một phiếu chi lương hoặc tạm ứng. */
    @GetMapping("/{id}/payable")
    public SalaryPayable payable(@PathVariable UUID id) {
        return service.payable(id);
    }

    /** Số còn phải nộp của pháp nhân chứa đơn vị {@code orgUnitId}, trong tháng lương chứa ngày {@code month}. */
    @GetMapping("/contributions-due")
    public ContributionAmounts contributionsDue(
            @RequestParam UUID orgUnitId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate month) {
        return service.contributionsDue(orgUnitId, YearMonth.from(month));
    }

    private static PaymentService.PaymentContent content(PaymentWriteRequest request) {
        PaymentKind kind = request.kind();
        String lateReason = request.lateReason();
        PaymentContributionRequest contribution = request.contribution();
        List<PaymentTaxLineRequest> taxLines = request.taxLines();
        return new PaymentService.PaymentContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.cashAccountId(), "cashAccountId"),
                kind == null ? PaymentKind.SUPPLIER : kind,
                request.supplierId(),
                request.customerId(),
                request.payeeName().strip(),
                request.supplierBankAccountId(),
                request.customerBankAccountId(),
                Objects.requireNonNull(request.amount(), "amount"),
                request.description().strip(),
                request.lines().stream()
                        .map(line -> new PaymentService.Allocation(
                                line.settleDocType().strip(),
                                Objects.requireNonNull(line.settleDocId(), "settleDocId"),
                                Objects.requireNonNull(line.amount(), "amount")))
                        .toList(),
                request.payableId(),
                lateReason == null || lateReason.isBlank() ? null : lateReason.strip(),
                contribution == null
                        ? null
                        : new PaymentPayroll.Contribution(
                                YearMonth.from(contribution.month()),
                                new ContributionAmounts(
                                        contribution.socialInsurance(),
                                        contribution.healthInsurance(),
                                        contribution.unemploymentInsurance(),
                                        contribution.unionFee(),
                                        contribution.incomeTax())),
                taxLines == null
                        ? List.of()
                        : taxLines.stream()
                                .map(line -> new PaymentService.TaxAllocation(
                                        Objects.requireNonNull(line.taxType(), "taxType"),
                                        line.accountCode(),
                                        line.period().strip(),
                                        Objects.requireNonNull(line.amount(), "amount")))
                                .toList());
    }

    private static ResponseEntity<PaymentView> withETag(Payment payment) {
        return ResponseEntity.ok().eTag(ETags.of(payment)).body(view(payment));
    }

    /**
     * Số tài khoản nhận tiền che chỉ còn bốn số cuối: phiếu chi đọc được với quyền {@code finance.payment:read} (không nhạy cảm)
     * nên không lộ cả số tài khoản của nhà cung cấp; số đầy đủ chỉ ở {@code /api/suppliers/{id}/bank-accounts} (quyền nhạy cảm).
     */
    static @Nullable String maskedAccountNo(@Nullable String accountNo) {
        if (accountNo == null) {
            return null;
        }
        String compact = accountNo.strip();
        return compact.length() <= 4 ? "****" : "****" + compact.substring(compact.length() - 4);
    }

    private static PaymentSummaryView summary(Payment payment) {
        return new PaymentSummaryView(
                payment.requireId(),
                payment.getDocNo(),
                payment.getDocDate(),
                payment.getOrgUnitId(),
                payment.getStatus(),
                payment.getCashAccountId(),
                payment.getKind(),
                payment.getSupplierId(),
                payment.getCustomerId(),
                payment.getPayeeName(),
                payment.getAmount(),
                payment.getDescription(),
                payment.getReversalOfId(),
                payment.getReversedById(),
                Objects.requireNonNull(payment.getVersion(), "version"));
    }

    private static PaymentView view(Payment payment) {
        PaymentPayroll payroll = payment.payroll();
        PaymentPayroll.Contribution contribution = payroll.contribution();
        return new PaymentView(
                payment.requireId(),
                payment.getDocNo(),
                payment.getDocDate(),
                payment.getOrgUnitId(),
                payment.getStatus(),
                payment.getCashAccountId(),
                payment.getKind(),
                payment.getSupplierId(),
                payment.getCustomerId(),
                payment.getPayeeName(),
                payment.getSupplierBankAccountId(),
                payment.getCustomerBankAccountId(),
                payment.getPayeeBankName(),
                maskedAccountNo(payment.getPayeeAccountNo()),
                payment.getPayeeAccountHolder(),
                payment.getPayeeChangedAt(),
                payment.extraApprovalLevels(),
                payment.getAmount(),
                payment.unallocatedAmount(),
                payment.getDescription(),
                payment.sortedLines().stream()
                        .map(line -> new PaymentLineView(
                                line.getLineNo(),
                                line.getSettleDocType(),
                                line.getSettleDocId(),
                                line.getAmount(),
                                SettledItemView.of(payment.openItemOf(line))))
                        .toList(),
                payroll.payableId(),
                payroll.lateReason(),
                contribution == null
                        ? null
                        : new PaymentContributionView(contribution.month().atDay(1), contribution.amounts()),
                payment.sortedTaxLines().stream()
                        .map(line -> new PaymentTaxLineView(
                                line.getLineNo(),
                                line.getTaxType(),
                                line.getAccountCode(),
                                line.getPeriod(),
                                line.getAmount()))
                        .toList(),
                payment.getReversalOfId(),
                payment.getReversedById(),
                payment.getWarnings(),
                Objects.requireNonNull(payment.getVersion(), "version"));
    }

    /**
     * Thân của lập và sửa phiếu nháp. {@code kind} trống là chi nhà cung cấp, loại này bắt buộc {@code supplierId}. Trả tiền khách hàng nêu
     * {@code customerId}, và từng dòng trỏ một khoản ở {@code /customer-credits}. Trả lương và tạm ứng nêu
     * {@code payableId}; nộp bảo hiểm và thuế TNCN nêu {@code contribution}; nộp thuế khác nêu {@code taxLines}. {@code lateReason} cho phần lương chi sau tháng trả dự kiến.
     */
    public record PaymentWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID cashAccountId,
            @Nullable PaymentKind kind,
            @Nullable UUID supplierId,
            @Nullable UUID customerId,
            @NotBlank @Size(max = 200) String payeeName,
            @Nullable UUID supplierBankAccountId,
            @Nullable UUID customerBankAccountId,
            @NotNull BigDecimal amount,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 200) List<@NotNull @Valid PaymentAllocationRequest> lines,
            @Nullable UUID payableId,
            @Nullable @Size(max = 500) String lateReason,
            @Nullable @Valid PaymentContributionRequest contribution,
            @Nullable @Size(max = 20) List<@NotNull @Valid PaymentTaxLineRequest> taxLines) {}

    /** {@code accountCode} trống là tài khoản mặc định của loại thuế; {@code period} dạng 2026-06, 2026-Q2 hoặc 2026. */
    public record PaymentTaxLineRequest(
            @NotNull TaxType taxType,
            @Nullable @Size(max = 20) String accountCode,
            @NotBlank @Size(max = 7) String period,
            @NotNull BigDecimal amount) {}

    public record PaymentTaxLineView(
            int lineNo, TaxType taxType, String accountCode, String period, BigDecimal amount) {}

    /** {@code heldAmount} là phần phiếu nộp thuế khác đang chờ duyệt hoặc chờ ghi sổ. */
    public record TaxDueView(
            TaxType taxType,
            String accountCode,
            BigDecimal dueAmount,
            BigDecimal heldAmount,
            BigDecimal availableAmount) {}

    /** {@code undeductedVat} lớn hơn 0 là chưa chạy chứng từ khấu trừ thuế GTGT của kỳ. */
    public record TaxDuesView(String period, LocalDate asOf, List<TaxDueView> dues, BigDecimal undeductedVat) {}

    /** {@code month} là một ngày bất kỳ của tháng lương; tổng năm số bằng số tiền chi. */
    public record PaymentContributionRequest(
            @NotNull LocalDate month,
            @NotNull BigDecimal socialInsurance,
            @NotNull BigDecimal healthInsurance,
            @NotNull BigDecimal unemploymentInsurance,
            @NotNull BigDecimal unionFee,
            @NotNull BigDecimal incomeTax) {}

    public record PaymentContributionView(LocalDate month, ContributionAmounts amounts) {}

    /** Một dòng phân bổ: chứng từ công nợ được đóng và số tiền đóng. */
    public record PaymentAllocationRequest(
            @NotBlank @Size(max = 30) String settleDocType,
            @NotNull UUID settleDocId,
            @NotNull BigDecimal amount) {}

    /** Ngày trống là hôm nay; lý do dài 10–500 ký tự, vào diễn giải của phiếu đảo. */
    public record PaymentReverseRequest(
            @Nullable LocalDate docDate,
            @NotBlank @Size(max = 500) String reason) {}

    public record PaymentCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record PaymentApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record PaymentSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID cashAccountId,
            PaymentKind kind,
            @Nullable UUID supplierId,
            @Nullable UUID customerId,
            String payeeName,
            BigDecimal amount,
            String description,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}

    /** {@code openItem} có khi {@code settleDocType} là {@code OPEN_ITEM}. */
    public record PaymentLineView(
            int lineNo,
            String settleDocType,
            UUID settleDocId,
            BigDecimal amount,
            @Nullable SettledItemView openItem) {}

    public record PaymentView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID cashAccountId,
            PaymentKind kind,
            @Nullable UUID supplierId,
            @Nullable UUID customerId,
            String payeeName,
            @Nullable UUID supplierBankAccountId,
            @Nullable UUID customerBankAccountId,
            @Nullable String payeeBankName,
            @Nullable String payeeAccountNoMasked,
            @Nullable String payeeAccountHolder,
            @Nullable Instant payeeChangedAt,
            int extraApprovalLevels,
            BigDecimal amount,
            BigDecimal unallocatedAmount,
            String description,
            List<PaymentLineView> lines,
            @Nullable UUID payableId,
            @Nullable String lateReason,
            @Nullable PaymentContributionView contribution,
            List<PaymentTaxLineView> taxLines,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            List<String> warnings,
            long version) {}
}
