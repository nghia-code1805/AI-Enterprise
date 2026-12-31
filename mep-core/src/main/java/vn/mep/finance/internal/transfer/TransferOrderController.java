package vn.mep.finance.internal.transfer;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.finance.internal.payment.PaymentKind;
import vn.mep.finance.internal.transfer.TransferOrder.TransferKind;
import vn.mep.finance.internal.transfer.TransferOrder.TransferStatus;
import vn.mep.finance.internal.transfer.TransferOrderLine.TransferLineStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Lệnh chuyển tiền (ADR 0061). Quyền và điều kiện kiểm ở {@link TransferOrderService}. */
@RestController
@Profile("api")
@RequestMapping(TransferOrderController.BASE_PATH)
public class TransferOrderController {

    static final String BASE_PATH = "/api/transfer-orders";

    private final TransferOrderService service;

    TransferOrderController(TransferOrderService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<TransferOrderSummaryView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable UUID cashAccountId,
            @RequestParam(required = false) @Nullable TransferStatus status,
            @SortableBy(
                            value = {"orderDate", "code", "createdAt"},
                            defaultSort = "code,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, cashAccountId, status, pageQuery.toPageable()))
                .map(TransferOrderController::summary);
    }

    /** Phiếu chi của quỹ còn đưa vào lệnh được, tối đa 500 phiếu cũ nhất. */
    @GetMapping("/candidates")
    public List<TransferCandidateView> candidates(@RequestParam UUID cashAccountId) {
        return service.candidates(cashAccountId).stream()
                .map(candidate -> new TransferCandidateView(
                        candidate.id(),
                        candidate.docNo(),
                        candidate.docDate(),
                        candidate.kind(),
                        candidate.payeeName(),
                        candidate.amount(),
                        candidate.description()))
                .toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<TransferOrderView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<TransferOrderView> create(@Valid @RequestBody TransferOrderCreateRequest request) {
        TransferOrderService.Detail detail =
                service.create(request.cashAccountId(), request.orderDate(), request.paymentIds());
        return ResponseEntity.created(
                        URI.create(BASE_PATH + "/" + detail.order().requireId()))
                .eTag(ETags.of(detail.order()))
                .body(view(detail));
    }

    /** Ghi nhận một lần xuất; tải tệp ở {@code Location} trong 15 phút. */
    @PostMapping("/{id}/exports")
    public ResponseEntity<TransferExportResultView> export(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        TransferOrderService.Exported exported = service.export(id, ETags.parseIfMatch(ifMatch));
        TransferOrderExport export = exported.export();
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + id + "/exports/" + export.requireId() + "/file"))
                .body(new TransferExportResultView(
                        export.requireId(),
                        export.getExportNo(),
                        export.getRowCount(),
                        export.getTotal(),
                        exported.changedAccounts()));
    }

    @GetMapping("/{id}/exports/{exportId}/file")
    public ResponseEntity<byte[]> file(@PathVariable UUID id, @PathVariable UUID exportId) {
        TransferOrderService.Download download = service.download(id, exportId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(download.fileName(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(MediaType.parseMediaType(download.file().contentType()))
                .body(download.file().bytes());
    }

    /** Hủy lệnh; lệnh đã xuất thì bắt buộc có lý do. */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<TransferOrderView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody TransferCancelRequest request) {
        String reason = request.reason();
        return withETag(service.cancel(
                id, ETags.parseIfMatch(ifMatch), reason == null || reason.isBlank() ? null : reason.strip()));
    }

    /** Ngân hàng chưa trả phiếu này; phiếu vào được lệnh khác. */
    @PostMapping("/{id}/lines/{lineId}/fail")
    public ResponseEntity<TransferOrderView> fail(
            @PathVariable UUID id,
            @PathVariable UUID lineId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody TransferFailRequest request) {
        return withETag(service.fail(
                id, lineId, ETags.parseIfMatch(ifMatch), request.reason().strip()));
    }

    private static ResponseEntity<TransferOrderView> withETag(TransferOrderService.Detail detail) {
        return ResponseEntity.ok().eTag(ETags.of(detail.order())).body(view(detail));
    }

    private static TransferOrderSummaryView summary(TransferOrderService.Summary summary) {
        TransferOrder order = summary.order();
        return new TransferOrderSummaryView(
                order.requireId(),
                order.getCode(),
                order.getCashAccountId(),
                order.getKind(),
                order.getOrderDate(),
                order.getStatus(),
                summary.paymentCount(),
                summary.total());
    }

    private static TransferOrderView view(TransferOrderService.Detail detail) {
        TransferOrder order = detail.order();
        return new TransferOrderView(
                order.requireId(),
                order.getCode(),
                order.getCashAccountId(),
                order.getKind(),
                order.getOrderDate(),
                order.getStatus(),
                order.getCancelReason(),
                TransferOrderService.total(detail.lines().stream()
                        .map(TransferOrderService.DetailLine::line)
                        .filter(TransferOrderLine::isActive)
                        .toList()),
                detail.lines().stream()
                        .map(line -> new TransferOrderLineView(
                                line.line().requireId(),
                                line.line().getLineNo(),
                                line.line().getPaymentId(),
                                line.paymentNo(),
                                line.payeeName(),
                                line.line().getAmount(),
                                line.line().getStatus(),
                                line.line().getFailReason()))
                        .toList(),
                detail.exports().stream()
                        .map(export -> new TransferExportView(
                                export.requireId(),
                                export.getExportNo(),
                                export.getRowCount(),
                                export.getTotal(),
                                export.getFileSha256(),
                                Objects.requireNonNull(export.getCreatedAt(), "createdAt"),
                                Objects.requireNonNull(export.getCreatedBy(), "createdBy")))
                        .toList(),
                detail.blocked().export(),
                detail.blocked().cancel(),
                detail.blocked().fail(),
                Objects.requireNonNull(order.getVersion(), "version"));
    }

    public record TransferOrderCreateRequest(
            @NotNull UUID cashAccountId,
            @NotNull LocalDate orderDate,

            @NotEmpty @Size(max = 5000) List<@NotNull UUID> paymentIds) {}

    /** @param reason bắt buộc từ 10 ký tự khi lệnh đã xuất */
    public record TransferCancelRequest(
            @Nullable @Size(max = 500) String reason) {}

    public record TransferFailRequest(
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    public record TransferCandidateView(
            UUID paymentId,
            String docNo,
            LocalDate docDate,
            PaymentKind kind,
            String payeeName,
            BigDecimal amount,
            String description) {}

    /** Phần đầu lệnh; số phiếu và tổng tiền chỉ tính phiếu còn hiệu lực. */
    public record TransferOrderSummaryView(
            UUID id,
            String code,
            UUID cashAccountId,
            TransferKind kind,
            LocalDate orderDate,
            TransferStatus status,
            int paymentCount,
            BigDecimal total) {}

    /**
     * @param exportBlockedReason vì sao người đang xem không xuất được tệp dù có quyền; {@code null} là không vướng gì
     * @param cancelBlockedReason như trên, cho việc hủy lệnh
     * @param failBlockedReason   như trên, cho việc ghi phiếu ngân hàng chưa trả
     */
    public record TransferOrderView(
            UUID id,
            String code,
            UUID cashAccountId,
            TransferKind kind,
            LocalDate orderDate,
            TransferStatus status,
            @Nullable String cancelReason,
            BigDecimal total,
            List<TransferOrderLineView> lines,
            List<TransferExportView> exports,
            @Nullable String exportBlockedReason,
            @Nullable String cancelBlockedReason,
            @Nullable String failBlockedReason,
            long version) {}

    public record TransferOrderLineView(
            UUID id,
            int lineNo,
            UUID paymentId,
            @Nullable String paymentNo,
            String payeeName,
            BigDecimal amount,
            TransferLineStatus status,
            @Nullable String failReason) {}

    public record TransferExportView(
            UUID id,
            int exportNo,
            int rowCount,
            BigDecimal total,
            String fileSha256,
            Instant exportedAt,
            UUID exportedBy) {}

    /**
     * @param exportNo        lần xuất thứ mấy của lệnh; từ 2 trở đi là có người đã cầm tệp trước đó
     * @param changedAccounts số phiếu chi có tài khoản nhận đã đổi hoặc ngừng dùng trong danh mục sau khi duyệt; tệp vẫn theo phiếu đã duyệt
     */
    public record TransferExportResultView(
            UUID id, int exportNo, int rowCount, BigDecimal total, List<String> changedAccounts) {}
}
