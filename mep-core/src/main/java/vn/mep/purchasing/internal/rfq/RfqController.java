package vn.mep.purchasing.internal.rfq;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.purchasing.internal.PriceVisibility;

/**
 * Yêu cầu báo giá ({@code /api/rfqs}); quyền kiểm ở {@link RfqService}. Giá các nhà cung cấp báo là {@code null} khi người xem thiếu
 * {@code purchasing.price:read} (mục 10.1).
 */
@RestController
@Profile("api")
@RequestMapping(RfqController.BASE_PATH)
public class RfqController {

    static final String BASE_PATH = "/api/rfqs";

    private final RfqService service;

    RfqController(RfqService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<RfqSummaryView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable RfqStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID requisitionId,
            @SortableBy(
                            value = {"code", "createdAt", "responseDue"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, status, orgUnitId, requisitionId, pageQuery.toPageable()))
                .map(RfqController::summary);
    }

    @PostMapping
    public ResponseEntity<RfqView> create(@Valid @RequestBody RfqCreateRequest request) {
        RfqService.RfqDetail detail = service.create(new RfqService.CreateInput(
                request.code(),
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.description().strip(),
                request.responseDue(),
                request.requisitionId(),
                request.lines() == null
                        ? List.of()
                        : request.lines().stream()
                                .map(line -> new RfqService.LineInput(
                                        Objects.requireNonNull(line.itemId(), "itemId"),
                                        Objects.requireNonNull(line.uomId(), "uomId"),
                                        Objects.requireNonNull(line.quantity(), "quantity")))
                                .toList(),
                request.supplierIds()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + detail.rfq().requireId()))
                .eTag(ETags.of(detail.rfq()))
                .body(view(detail));
    }

    @GetMapping("/{id}")
    public ResponseEntity<RfqView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<RfqView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody RfqUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.description().strip(),
                request.responseDue(),
                request.supplierIds()));
    }

    /** Ghi báo giá của một nhà cung cấp (thay cả báo giá cũ của họ). */
    @PutMapping("/{id}/quotes/{supplierId}")
    public ResponseEntity<RfqView> quote(
            @PathVariable UUID id,
            @PathVariable UUID supplierId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody RfqQuoteRequest request) {
        return withETag(service.quote(
                id,
                ETags.parseIfMatch(ifMatch),
                supplierId,
                request.note(),
                request.lines().stream()
                        .map(line -> new RfqService.PriceInput(
                                Objects.requireNonNull(line.rfqLineId(), "rfqLineId"),
                                Objects.requireNonNull(line.unitPrice(), "unitPrice")))
                        .toList()));
    }

    /** Chọn nhà cung cấp và sinh đơn mua nháp ({@code purchaseOrderId} của phản hồi). */
    @PostMapping("/{id}/close")
    public ResponseEntity<RfqView> close(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody RfqCloseRequest request) {
        return withETag(service.close(
                id,
                ETags.parseIfMatch(ifMatch),
                new RfqService.CloseInput(
                        Objects.requireNonNull(request.supplierId(), "supplierId"),
                        Objects.requireNonNull(request.docDate(), "docDate"),
                        Objects.requireNonNull(request.warehouseId(), "warehouseId"))));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<RfqView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody RfqCancelRequest request) {
        return withETag(service.cancel(id, ETags.parseIfMatch(ifMatch), request.reason()));
    }

    private static ResponseEntity<RfqView> withETag(RfqService.RfqDetail detail) {
        return ResponseEntity.ok().eTag(ETags.of(detail.rfq())).body(view(detail));
    }

    private static RfqSummaryView summary(Rfq rfq) {
        return new RfqSummaryView(
                rfq.requireId(),
                rfq.getCode(),
                rfq.getDescription(),
                rfq.getOrgUnitId(),
                rfq.getResponseDue(),
                rfq.getStatus(),
                rfq.getSelectedSupplierId(),
                Objects.requireNonNull(rfq.getVersion(), "version"));
    }

    private static RfqView view(RfqService.RfqDetail detail) {
        Rfq rfq = detail.rfq();
        boolean price = PriceVisibility.visible();
        return new RfqView(
                rfq.requireId(),
                rfq.getCode(),
                rfq.getDescription(),
                rfq.getOrgUnitId(),
                rfq.getResponseDue(),
                rfq.getRequisitionId(),
                rfq.getStatus(),
                rfq.getSelectedSupplierId(),
                rfq.getCancelReason(),
                detail.purchaseOrderId(),
                rfq.sortedLines().stream()
                        .map(line -> new RfqLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getItemId(),
                                line.getUomId(),
                                line.getQuantity()))
                        .toList(),
                rfq.sortedSuppliers().stream()
                        .map(supplier -> supplierView(rfq, supplier, price))
                        .toList(),
                Objects.requireNonNull(rfq.getVersion(), "version"));
    }

    private static RfqSupplierView supplierView(Rfq rfq, RfqSupplier supplier, boolean price) {
        Map<UUID, BigDecimal> prices = supplier.prices();
        BigDecimal total = BigDecimal.ZERO;
        for (RfqLine line : rfq.sortedLines()) {
            BigDecimal unitPrice = prices.get(line.requireId());
            if (unitPrice != null) {
                total = total.add(Amounts.lineAmount(line.getQuantity(), unitPrice));
            }
        }
        boolean complete = prices.size() == rfq.sortedLines().size();
        return new RfqSupplierView(
                supplier.getSupplierId(),
                supplier.getNote(),
                complete,
                price && complete ? total : null,
                rfq.sortedLines().stream()
                        .filter(line -> prices.containsKey(line.requireId()))
                        .map(line -> new RfqQuoteView(line.requireId(), price ? prices.get(line.requireId()) : null))
                        .toList());
    }

    /** Có {@code requisitionId} thì dòng chép từ đề nghị mua, không gửi {@code lines}. */
    public record RfqCreateRequest(
            @NotBlank @Size(max = 30) String code,
            @NotNull UUID orgUnitId,
            @NotBlank @Size(max = 1000) String description,
            @Nullable LocalDate responseDue,
            @Nullable UUID requisitionId,
            @Nullable @Size(max = 200) List<@NotNull @Valid RfqLineRequest> lines,
            @NotNull @Size(max = 20) List<@NotNull UUID> supplierIds) {}

    public record RfqLineRequest(
            @NotNull UUID itemId,
            @NotNull UUID uomId,
            @NotNull BigDecimal quantity) {}

    public record RfqUpdateRequest(
            @NotBlank @Size(max = 1000) String description,
            @Nullable LocalDate responseDue,
            @NotNull @Size(max = 20) List<@NotNull UUID> supplierIds) {}

    public record RfqQuoteRequest(
            @Nullable @Size(max = 500) String note,
            @NotNull @Size(max = 200) List<@NotNull @Valid RfqQuoteLineRequest> lines) {}

    /** Đơn giá trước thuế theo đơn vị tính của dòng hỏi giá. */
    public record RfqQuoteLineRequest(
            @NotNull UUID rfqLineId, @NotNull BigDecimal unitPrice) {}

    /** Nhà cung cấp được chọn, ngày và kho nhận của đơn mua sẽ sinh. */
    public record RfqCloseRequest(
            @NotNull UUID supplierId,
            @NotNull LocalDate docDate,
            @NotNull UUID warehouseId) {}

    public record RfqCancelRequest(
            @NotBlank @Size(max = 500) String reason) {}

    public record RfqSummaryView(
            UUID id,
            String code,
            String description,
            UUID orgUnitId,
            @Nullable LocalDate responseDue,
            RfqStatus status,
            @Nullable UUID selectedSupplierId,
            long version) {}

    public record RfqLineView(UUID id, int lineNo, UUID itemId, UUID uomId, BigDecimal quantity) {}

    public record RfqQuoteView(UUID rfqLineId, @Nullable BigDecimal unitPrice) {}

    /** {@code complete}: đã báo giá đủ mọi dòng; {@code amount}: tổng trước thuế, chỉ có khi báo đủ. */
    public record RfqSupplierView(
            UUID supplierId,
            @Nullable String note,
            boolean complete,
            @Nullable BigDecimal amount,
            List<RfqQuoteView> quotes) {}

    public record RfqView(
            UUID id,
            String code,
            String description,
            UUID orgUnitId,
            @Nullable LocalDate responseDue,
            @Nullable UUID requisitionId,
            RfqStatus status,
            @Nullable UUID selectedSupplierId,
            @Nullable String cancelReason,
            @Nullable UUID purchaseOrderId,
            List<RfqLineView> lines,
            List<RfqSupplierView> suppliers,
            long version) {}
}
