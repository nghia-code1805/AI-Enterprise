package vn.mep.finance.internal.receipt;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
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
import vn.mep.hr.SalaryReturn;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Phiếu thu tiền khách hàng FIN-RCV ({@code /api/receipts}, ADR 0035). Quyền kiểm ở {@link ReceiptService}; sửa, xóa, duyệt và
 * trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(ReceiptController.BASE_PATH)
public class ReceiptController {

    static final String BASE_PATH = "/api/receipts";

    private final ReceiptService service;

    private final ReceiptPrint print;

    ReceiptController(ReceiptService service, ReceiptPrint print) {
        this.service = service;
        this.print = print;
    }

    /** Phiếu có ngày trong {@code [from, to]}, không kèm dòng; {@code settleDocId} là phiếu có dòng đóng chứng từ đó. */
    @GetMapping
    public PageResult<ReceiptSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable ReceiptKind kind,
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
                        new ReceiptService.Filter(
                                q, status, kind, customerId, supplierId, cashAccountId, orgUnitId, settleDocId),
                        pageQuery.toPageable()))
                .map(ReceiptController::summary);
    }

    /** Lập phiếu nháp: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<ReceiptView> create(@Valid @RequestBody ReceiptWriteRequest request) {
        Receipt receipt = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + receipt.requireId()))
                .eTag(ETags.of(receipt))
                .body(view(receipt));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ReceiptView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa phiếu nháp: thay phần đầu và cả bộ dòng. */
    @PutMapping("/{id}")
    public ResponseEntity<ReceiptView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ReceiptWriteRequest request) {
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
    public ResponseEntity<ReceiptView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable ReceiptCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì phiếu được cấp số và sự kiện FIN-RCV được phát cho bộ hạch toán. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<ReceiptView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ReceiptApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả phiếu về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<ReceiptView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ReceiptCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của phiếu đã ghi sổ (ADR 0067): 201 kèm {@code Location} và {@code ETag} của phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<ReceiptView> reverse(
            @PathVariable UUID id, @Valid @RequestBody ReceiptReverseRequest request) {
        Receipt reversal = service.reverse(id, request.docDate(), request.reason());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    /** Lương ngân hàng đã trả lại mà chưa có phiếu thu; không có tên người. */
    @GetMapping("/salary-returns")
    public List<SalaryReturn> salaryReturns() {
        return service.openSalaryReturns();
    }

    /** Từng khoản khách hàng còn nợ, hoặc nhà cung cấp đang nợ lại, và số còn đóng được; nêu đúng một đối tác. */
    @GetMapping("/open-debts")
    public List<OpenDebtView> openDebts(
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID supplierId) {
        return OpenDebtView.of(service.openDebts(customerId, supplierId));
    }

    /** Bản in theo mẫu 01-TT, chỉ cho phiếu thu tiền mặt. */
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        return print.pdf(id).toResponse();
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ReceiptService.ReceiptContent content(ReceiptWriteRequest request) {
        return new ReceiptService.ReceiptContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.cashAccountId(), "cashAccountId"),
                request.kind() == null ? ReceiptKind.CUSTOMER : request.kind(),
                request.customerId(),
                request.supplierId(),
                request.payerName().strip(),
                Objects.requireNonNull(request.amount(), "amount"),
                request.description().strip(),
                request.bankRef() == null || request.bankRef().isBlank()
                        ? null
                        : request.bankRef().strip(),
                request.lines().stream()
                        .map(line -> new ReceiptService.Allocation(
                                line.settleDocType().strip(),
                                Objects.requireNonNull(line.settleDocId(), "settleDocId"),
                                Objects.requireNonNull(line.amount(), "amount")))
                        .toList(),
                request.salaryReturnIds() == null ? List.of() : request.salaryReturnIds());
    }

    private static ResponseEntity<ReceiptView> withETag(Receipt receipt) {
        return ResponseEntity.ok().eTag(ETags.of(receipt)).body(view(receipt));
    }

    private static ReceiptSummaryView summary(Receipt receipt) {
        return new ReceiptSummaryView(
                receipt.requireId(),
                receipt.getDocNo(),
                receipt.getDocDate(),
                receipt.getOrgUnitId(),
                receipt.getStatus(),
                receipt.getCashAccountId(),
                receipt.getKind(),
                receipt.getCustomerId(),
                receipt.getSupplierId(),
                receipt.getPayerName(),
                receipt.getAmount(),
                receipt.getDescription(),
                receipt.getReversalOfId(),
                receipt.getReversedById(),
                Objects.requireNonNull(receipt.getVersion(), "version"));
    }

    private static ReceiptView view(Receipt receipt) {
        return new ReceiptView(
                receipt.requireId(),
                receipt.getDocNo(),
                receipt.getDocDate(),
                receipt.getOrgUnitId(),
                receipt.getStatus(),
                receipt.getCashAccountId(),
                receipt.getKind(),
                receipt.getCustomerId(),
                receipt.getSupplierId(),
                receipt.getPayerName(),
                receipt.getAmount(),
                receipt.unallocatedAmount(),
                receipt.getDescription(),
                receipt.getBankRef(),
                receipt.sortedLines().stream()
                        .map(line -> new ReceiptLineView(
                                line.getLineNo(),
                                line.getSettleDocType(),
                                line.getSettleDocId(),
                                line.getAmount(),
                                SettledItemView.of(receipt.openItemOf(line))))
                        .toList(),
                receipt.sortedSalaryLines().stream()
                        .map(line -> new ReceiptSalaryLineView(
                                line.getLineNo(),
                                line.getPayoutLineId(),
                                line.getPayrollNo(),
                                line.getAccountSuffix(),
                                line.getAmount()))
                        .toList(),
                receipt.getWarnings(),
                receipt.getReversalOfId(),
                receipt.getReversedById(),
                Objects.requireNonNull(receipt.getVersion(), "version"));
    }

    /**
     * Thân của lập và sửa phiếu nháp. {@code kind} trống là thu tiền khách hàng, khi đó {@code customerId} bắt buộc. Phiếu hoàn lương nêu các
     * khoản ở {@code salaryReturnIds} và để {@code lines} rỗng. Phiếu nhà cung cấp hoàn tiền có {@code supplierId}, dòng chỉ đóng
     * {@code SUPPLIER_CREDIT_NOTE}.
     */
    public record ReceiptWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID cashAccountId,
            @Nullable ReceiptKind kind,
            @Nullable UUID customerId,
            @Nullable UUID supplierId,
            @NotBlank @Size(max = 200) String payerName,
            @NotNull BigDecimal amount,
            @NotBlank @Size(max = 1000) String description,
            @Nullable @Size(max = 100) String bankRef,
            @NotNull @Size(max = 200) List<@NotNull @Valid ReceiptAllocationRequest> lines,
            @Nullable @Size(max = 5000) List<@NotNull UUID> salaryReturnIds) {}

    /** Một dòng phân bổ: chứng từ công nợ được đóng và số tiền đóng. */
    public record ReceiptAllocationRequest(
            @NotBlank @Size(max = 30) String settleDocType,
            @NotNull UUID settleDocId,
            @NotNull BigDecimal amount) {}

    /** Ngày trống là hôm nay; lý do dài 10–500 ký tự, vào diễn giải của phiếu đảo. */
    public record ReceiptReverseRequest(
            @Nullable LocalDate docDate,
            @NotBlank @Size(max = 500) String reason) {}

    public record ReceiptCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record ReceiptApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record ReceiptSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID cashAccountId,
            ReceiptKind kind,
            @Nullable UUID customerId,
            @Nullable UUID supplierId,
            String payerName,
            BigDecimal amount,
            String description,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}

    /** {@code openItem} có khi {@code settleDocType} là {@code OPEN_ITEM}. */
    public record ReceiptLineView(
            int lineNo,
            String settleDocType,
            UUID settleDocId,
            BigDecimal amount,
            @Nullable SettledItemView openItem) {}

    /** Một khoản lương bị trả lại; {@code accountSuffix} là bốn số cuối tài khoản nhận. */
    public record ReceiptSalaryLineView(
            int lineNo,
            UUID payoutLineId,
            String payrollNo,
            @Nullable String accountSuffix,
            BigDecimal amount) {}

    public record ReceiptView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID cashAccountId,
            ReceiptKind kind,
            @Nullable UUID customerId,
            @Nullable UUID supplierId,
            String payerName,
            BigDecimal amount,
            BigDecimal unallocatedAmount,
            String description,
            @Nullable String bankRef,
            List<ReceiptLineView> lines,
            List<ReceiptSalaryLineView> salaryLines,
            List<String> warnings,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}
}
