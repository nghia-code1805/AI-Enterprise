package vn.mep.finance.internal.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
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
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Phiếu chi tiền nhà cung cấp FIN-PAY ({@code /api/payments}, ADR 0036). Quyền kiểm ở {@link PaymentService}; sửa, xóa, duyệt và
 * trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(PaymentController.BASE_PATH)
public class PaymentController {

    static final String BASE_PATH = "/api/payments";

    private final PaymentService service;

    PaymentController(PaymentService service) {
        this.service = service;
    }

    /** Phiếu có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có (không kèm dòng). */
    @GetMapping
    public PageResult<PaymentSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, pageQuery.toPageable()))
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

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static PaymentService.PaymentContent content(PaymentWriteRequest request) {
        return new PaymentService.PaymentContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.cashAccountId(), "cashAccountId"),
                Objects.requireNonNull(request.supplierId(), "supplierId"),
                request.payeeName().strip(),
                request.supplierBankAccountId(),
                Objects.requireNonNull(request.amount(), "amount"),
                request.description().strip(),
                request.lines().stream()
                        .map(line -> new PaymentService.Allocation(
                                line.settleDocType().strip(),
                                Objects.requireNonNull(line.settleDocId(), "settleDocId"),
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
                payment.getSupplierId(),
                payment.getPayeeName(),
                payment.getAmount(),
                payment.getDescription(),
                Objects.requireNonNull(payment.getVersion(), "version"));
    }

    private static PaymentView view(Payment payment) {
        return new PaymentView(
                payment.requireId(),
                payment.getDocNo(),
                payment.getDocDate(),
                payment.getOrgUnitId(),
                payment.getStatus(),
                payment.getCashAccountId(),
                payment.getSupplierId(),
                payment.getPayeeName(),
                payment.getSupplierBankAccountId(),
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
                                line.getLineNo(), line.getSettleDocType(), line.getSettleDocId(), line.getAmount()))
                        .toList(),
                Objects.requireNonNull(payment.getVersion(), "version"));
    }

    /** Thân của lập và sửa phiếu nháp. */
    public record PaymentWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID cashAccountId,
            @NotNull UUID supplierId,
            @NotBlank @Size(max = 200) String payeeName,
            @Nullable UUID supplierBankAccountId,
            @NotNull BigDecimal amount,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 200) List<@NotNull @Valid PaymentAllocationRequest> lines) {}

    /** Một dòng phân bổ: chứng từ công nợ được đóng và số tiền đóng. */
    public record PaymentAllocationRequest(
            @NotBlank @Size(max = 30) String settleDocType,
            @NotNull UUID settleDocId,
            @NotNull BigDecimal amount) {}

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
            UUID supplierId,
            String payeeName,
            BigDecimal amount,
            String description,
            long version) {}

    public record PaymentLineView(int lineNo, String settleDocType, UUID settleDocId, BigDecimal amount) {}

    public record PaymentView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID cashAccountId,
            UUID supplierId,
            String payeeName,
            @Nullable UUID supplierBankAccountId,
            @Nullable String payeeBankName,
            @Nullable String payeeAccountNoMasked,
            @Nullable String payeeAccountHolder,
            @Nullable Instant payeeChangedAt,
            int extraApprovalLevels,
            BigDecimal amount,
            BigDecimal unallocatedAmount,
            String description,
            List<PaymentLineView> lines,
            long version) {}
}
