package vn.mep.accounting.internal.allocation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Chứng từ ghi nhận chi phí chờ phân bổ ({@code /api/deferred-expense-recognitions}, ADR 0039). Quyền kiểm ở {@link
 * DeferredExpenseRecognitionService}; sửa, xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(DeferredExpenseRecognitionController.BASE_PATH)
public class DeferredExpenseRecognitionController {

    static final String BASE_PATH = "/api/deferred-expense-recognitions";

    private final DeferredExpenseRecognitionService service;

    DeferredExpenseRecognitionController(DeferredExpenseRecognitionService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, {@code q} tìm trong số chứng từ, số hóa đơn, mã thẻ, tên và diễn giải. */
    @GetMapping
    public PageResult<DeferredExpenseRecognitionView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID supplierId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new DeferredExpenseRecognitionService.Filter(q, status, orgUnitId, supplierId),
                        pageQuery.toPageable()))
                .map(DeferredExpenseRecognitionController::view);
    }

    /** Lập chứng từ nháp: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<DeferredExpenseRecognitionView> create(
            @Valid @RequestBody DeferredExpenseRecognitionWriteRequest request) {
        DeferredExpenseRecognition recognition = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + recognition.requireId()))
                .eTag(ETags.of(recognition))
                .body(view(recognition));
    }

    @GetMapping("/{id}")
    public ResponseEntity<DeferredExpenseRecognitionView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<DeferredExpenseRecognitionView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody DeferredExpenseRecognitionWriteRequest request) {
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
    public ResponseEntity<DeferredExpenseRecognitionView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable DeferredExpenseRecognitionCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, tạo thẻ, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<DeferredExpenseRecognitionView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable DeferredExpenseRecognitionApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<DeferredExpenseRecognitionView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable DeferredExpenseRecognitionCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<DeferredExpenseRecognitionView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable DeferredExpenseRecognitionReverseRequest request) {
        DeferredExpenseRecognition reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.reason());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static DeferredExpenseRecognition.Content content(DeferredExpenseRecognitionWriteRequest request) {
        String vatAccount =
                request.vatAccount() == null ? null : request.vatAccount().strip();
        String invoiceNo = request.invoiceNo() == null || request.invoiceNo().isBlank()
                ? null
                : request.invoiceNo().strip();
        return new DeferredExpenseRecognition.Content(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.supplierId(), "supplierId"),
                invoiceNo,
                request.invoiceDate(),
                request.cardCode().strip(),
                request.cardName().strip(),
                Objects.requireNonNull(request.cardOrgUnitId(), "cardOrgUnitId"),
                request.deferredAccount().strip(),
                request.expenseAccount().strip(),
                vatAccount == null || vatAccount.isEmpty() ? null : vatAccount,
                Objects.requireNonNull(request.amount(), "amount"),
                request.vatAmount() == null ? BigDecimal.ZERO : request.vatAmount(),
                request.periods(),
                Objects.requireNonNull(request.allocationStart(), "allocationStart"),
                request.description().strip());
    }

    private static ResponseEntity<DeferredExpenseRecognitionView> withETag(DeferredExpenseRecognition recognition) {
        return ResponseEntity.ok().eTag(ETags.of(recognition)).body(view(recognition));
    }

    private static DeferredExpenseRecognitionView view(DeferredExpenseRecognition r) {
        return new DeferredExpenseRecognitionView(
                r.requireId(),
                r.getDocNo(),
                r.getDocDate(),
                r.getOrgUnitId(),
                r.getStatus(),
                r.getSupplierId(),
                r.getInvoiceNo(),
                r.getInvoiceDate(),
                r.getCardCode(),
                r.getCardName(),
                r.getCardOrgUnitId(),
                r.getDeferredAccount(),
                r.getExpenseAccount(),
                r.getVatAccount(),
                r.getAmount(),
                r.getVatAmount(),
                r.getPeriods(),
                r.getAllocationStart(),
                r.getDescription(),
                r.getReversalOfId(),
                r.getReversedById(),
                Objects.requireNonNull(r.getVersion(), "version"));
    }

    /** Thân của lập và sửa chứng từ nháp; {@code allocationStart} là ngày bất kỳ trong tháng phân bổ đầu tiên. */
    public record DeferredExpenseRecognitionWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID supplierId,
            @Nullable @Size(max = 50) String invoiceNo,
            @Nullable LocalDate invoiceDate,
            @NotBlank @Size(max = 30) String cardCode,
            @NotBlank @Size(max = 200) String cardName,
            @NotNull UUID cardOrgUnitId,
            @NotBlank @Size(max = 20) String deferredAccount,
            @NotBlank @Size(max = 20) String expenseAccount,
            @Nullable @Size(max = 20) String vatAccount,
            @NotNull BigDecimal amount,
            @Nullable BigDecimal vatAmount,
            @Min(1) @Max(1200) int periods,
            @NotNull LocalDate allocationStart,
            @NotBlank @Size(max = 1000) String description) {}

    /** Ngày (trống là hôm nay) và lý do đảo, 10–500 ký tự. */
    public record DeferredExpenseRecognitionReverseRequest(
            @Nullable LocalDate docDate, @Nullable String reason) {}

    public record DeferredExpenseRecognitionCommentRequest(
            @Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record DeferredExpenseRecognitionApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record DeferredExpenseRecognitionView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID supplierId,
            @Nullable String invoiceNo,
            @Nullable LocalDate invoiceDate,
            String cardCode,
            String cardName,
            UUID cardOrgUnitId,
            String deferredAccount,
            String expenseAccount,
            @Nullable String vatAccount,
            BigDecimal amount,
            BigDecimal vatAmount,
            int periods,
            LocalDate allocationStart,
            String description,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}
}
