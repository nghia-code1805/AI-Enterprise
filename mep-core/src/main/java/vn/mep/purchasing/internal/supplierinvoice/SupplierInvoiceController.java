package vn.mep.purchasing.internal.supplierinvoice;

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
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.purchasing.internal.PriceVisibility;

/**
 * Hóa đơn mua ({@code /api/supplier-invoices}); quyền kiểm ở {@link SupplierInvoiceService}. Giá (đơn giá, thành tiền, giá
 * tạm, thuế, tổng, phần điều chỉnh) là {@code null} khi người xem thiếu {@code purchasing.price:read} (mục 10.1).
 */
@RestController
@Profile("api")
@RequestMapping(SupplierInvoiceController.BASE_PATH)
public class SupplierInvoiceController {

    static final String BASE_PATH = "/api/supplier-invoices";

    private final SupplierInvoiceService service;

    SupplierInvoiceController(SupplierInvoiceService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<SupplierInvoiceSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable SupplierInvoiceKind kind,
            @RequestParam(required = false) @Nullable UUID supplierId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID purchaseOrderId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        boolean price = PriceVisibility.visible();
        return PageResult.of(service.page(
                        from,
                        to,
                        new SupplierInvoiceService.Filter(q, status, kind, supplierId, orgUnitId, purchaseOrderId),
                        pageQuery.toPageable()))
                .map(invoice -> summary(invoice, price));
    }

    @PostMapping
    public ResponseEntity<SupplierInvoiceView> create(@Valid @RequestBody SupplierInvoiceWriteRequest request) {
        SupplierInvoice invoice = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + invoice.requireId()))
                .eTag(ETags.of(invoice))
                .body(view(invoice, PriceVisibility.visible()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SupplierInvoiceView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SupplierInvoiceView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SupplierInvoiceWriteRequest request) {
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
    public ResponseEntity<SupplierInvoiceView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable SupplierInvoiceCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<SupplierInvoiceView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SupplierInvoiceApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<SupplierInvoiceView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SupplierInvoiceCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của hóa đơn đã ghi sổ (ADR 0068): 201 kèm {@code Location} và {@code ETag} của phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<SupplierInvoiceView> reverse(
            @PathVariable UUID id, @Valid @RequestBody SupplierInvoiceReverseRequest request) {
        SupplierInvoice reversal = service.reverse(id, request.docDate(), request.reason());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal, PriceVisibility.visible()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static SupplierInvoiceService.InvoiceContent content(SupplierInvoiceWriteRequest request) {
        return new SupplierInvoiceService.InvoiceContent(
                request.kind() == null ? SupplierInvoiceKind.GOODS : request.kind(),
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.supplierId(), "supplierId"),
                request.invoiceSeries(),
                request.invoiceNo(),
                Objects.requireNonNull(request.invoiceDate(), "invoiceDate"),
                request.description().strip(),
                orEmpty(request.lines()).stream()
                        .map(line -> new SupplierInvoiceService.LineInput(
                                Objects.requireNonNull(line.receiptLineId(), "receiptLineId"),
                                Objects.requireNonNull(line.quantity(), "quantity"),
                                Objects.requireNonNull(line.unitPrice(), "unitPrice")))
                        .toList(),
                orEmpty(request.serviceLines()).stream()
                        .map(line -> new SupplierInvoiceService.ServiceInput(
                                line.description(),
                                line.purpose() == null ? ServiceLinePurpose.EXPENSE : line.purpose(),
                                line.expenseAccount(),
                                line.expenseOrgUnitId(),
                                line.basis() == null ? LandedCostBasis.VALUE : line.basis(),
                                orEmpty(line.allocations()).stream()
                                        .map(part -> new SupplierInvoiceService.AllocationInput(
                                                Objects.requireNonNull(part.receiptLineId(), "receiptLineId"),
                                                part.amount()))
                                        .toList(),
                                Objects.requireNonNull(line.amount(), "amount"),
                                Objects.requireNonNull(line.vatCategory(), "vatCategory")))
                        .toList(),
                orEmpty(request.assetLines()).stream()
                        .map(line -> new SupplierInvoiceService.AssetInput(
                                line.assetName(),
                                Objects.requireNonNull(line.assetOrgUnitId(), "assetOrgUnitId"),
                                line.assetAccount(),
                                line.accumulatedAccount(),
                                line.expenseAccount(),
                                Objects.requireNonNull(line.usefulLifeMonths(), "usefulLifeMonths"),
                                Objects.requireNonNull(line.inServiceDate(), "inServiceDate"),
                                Objects.requireNonNull(line.amount(), "amount"),
                                Objects.requireNonNull(line.vatCategory(), "vatCategory")))
                        .toList());
    }

    private static <T> List<T> orEmpty(@Nullable List<T> lines) {
        return lines == null ? List.of() : lines;
    }

    private static ResponseEntity<SupplierInvoiceView> withETag(SupplierInvoice invoice) {
        return ResponseEntity.ok().eTag(ETags.of(invoice)).body(view(invoice, PriceVisibility.visible()));
    }

    private static @Nullable BigDecimal shown(@Nullable BigDecimal value, boolean price) {
        return price ? value : null;
    }

    private static SupplierInvoiceSummaryView summary(SupplierInvoice invoice, boolean price) {
        return new SupplierInvoiceSummaryView(
                invoice.requireId(),
                invoice.getDocNo(),
                invoice.getDocDate(),
                invoice.getOrgUnitId(),
                invoice.getStatus(),
                invoice.getKind(),
                invoice.getSupplierId(),
                invoice.getInvoiceSeries(),
                invoice.getInvoiceNo(),
                invoice.getInvoiceDate(),
                invoice.getDueDate(),
                shown(invoice.getTotalAmount(), price),
                invoice.isPriceVariance(),
                invoice.getReversalOfId(),
                invoice.getReversedById(),
                Objects.requireNonNull(invoice.getVersion(), "version"));
    }

    private static SupplierInvoiceView view(SupplierInvoice invoice, boolean price) {
        return new SupplierInvoiceView(
                invoice.requireId(),
                invoice.getDocNo(),
                invoice.getDocDate(),
                invoice.getOrgUnitId(),
                invoice.getStatus(),
                invoice.getKind(),
                invoice.getSupplierId(),
                invoice.getInvoiceSeries(),
                invoice.getInvoiceNo(),
                invoice.getInvoiceDate(),
                invoice.getDueDate(),
                invoice.getDescription(),
                invoice.isPriceVariance(),
                invoice.extraApprovalLevels(),
                shown(invoice.getProvisionalAmount(), price),
                shown(invoice.getAmount(), price),
                shown(invoice.getVatAmount(), price),
                shown(invoice.getTotalAmount(), price),
                invoice.sortedLines().stream()
                        .map(line -> new SupplierInvoiceLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getReceiptLineId(),
                                line.getStockMoveLineId(),
                                line.getPurchaseOrderLineId(),
                                invoice.receipt(line.getReceiptLineId()).getPurchaseOrderId(),
                                invoice.receipt(line.getReceiptLineId()).getStockMoveId(),
                                invoice.receipt(line.getReceiptLineId()).getReceivedOn(),
                                line.getItemId(),
                                line.getQuantity(),
                                shown(line.getUnitPrice(), price),
                                shown(line.getAmount(), price),
                                line.getVatCategory(),
                                line.getVatRate(),
                                shown(line.getVatAmount(), price),
                                shown(line.getProvisionalAmount(), price),
                                shown(line.getStockAdjustment(), price),
                                shown(line.getIssuedAdjustment(), price)))
                        .toList(),
                invoice.sortedServiceLines().stream()
                        .map(line -> new SupplierInvoiceServiceLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getDescription(),
                                line.getPurpose(),
                                line.getExpenseAccount(),
                                line.getExpenseOrgUnitId(),
                                line.getBasis(),
                                line.sortedAllocations().stream()
                                        .map(part -> new LandedCostAllocationView(
                                                part.requireId(),
                                                part.getReceiptLineId(),
                                                invoice.receipt(part.getReceiptLineId())
                                                        .getPurchaseOrderId(),
                                                invoice.receipt(part.getReceiptLineId())
                                                        .getStockMoveId(),
                                                invoice.receipt(part.getReceiptLineId())
                                                        .getReceivedOn(),
                                                part.getItemId(),
                                                shown(part.getAmount(), price),
                                                shown(part.getStockAdjustment(), price),
                                                shown(part.getIssuedAdjustment(), price)))
                                        .toList(),
                                shown(line.getAmount(), price),
                                line.getVatCategory(),
                                line.getVatRate(),
                                shown(line.getVatAmount(), price)))
                        .toList(),
                invoice.sortedAssetLines().stream()
                        .map(line -> new SupplierInvoiceAssetLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getAssetName(),
                                line.getAssetOrgUnitId(),
                                line.getAssetAccount(),
                                line.getAccumulatedAccount(),
                                line.getExpenseAccount(),
                                line.getUsefulLifeMonths(),
                                line.getInServiceDate(),
                                shown(line.getAmount(), price),
                                line.getVatCategory(),
                                line.getVatRate(),
                                shown(line.getVatAmount(), price)))
                        .toList(),
                invoice.getWarnings(),
                invoice.getReversalOfId(),
                invoice.getReversedById(),
                Objects.requireNonNull(invoice.getVersion(), "version"));
    }

    /** {@code kind} trống là {@code GOODS}; chỉ gửi danh sách dòng của đúng loại hóa đơn. */
    public record SupplierInvoiceWriteRequest(
            @Nullable SupplierInvoiceKind kind,
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID supplierId,
            @Nullable @Size(max = 20) String invoiceSeries,
            @NotBlank @Size(max = 50) String invoiceNo,
            @NotNull LocalDate invoiceDate,
            @NotBlank @Size(max = 1000) String description,
            @Nullable @Size(max = 200) List<@NotNull @Valid SupplierInvoiceLineRequest> lines,
            @Nullable @Size(max = 200) List<@NotNull @Valid SupplierInvoiceServiceLineRequest> serviceLines,
            @Nullable @Size(max = 50) List<@NotNull @Valid SupplierInvoiceAssetLineRequest> assetLines) {}

    /**
     * Một dòng dịch vụ: tiền là VND nguyên trước thuế, thuế suất hệ thống tra theo ngày hóa đơn. {@code purpose} trống là {@code EXPENSE}, cần
     * tài khoản và đơn vị chịu chi phí. {@code LANDED_COST} thay hai trường đó bằng {@code basis} (trống là {@code VALUE}) và
     * {@code allocations}.
     */
    public record SupplierInvoiceServiceLineRequest(
            @NotBlank @Size(max = 500) String description,
            @Nullable ServiceLinePurpose purpose,
            @Nullable @Size(max = 20) String expenseAccount,
            @Nullable UUID expenseOrgUnitId,
            @Nullable LandedCostBasis basis,
            @Nullable @Size(max = 200) List<@NotNull @Valid LandedCostAllocationRequest> allocations,
            @NotNull BigDecimal amount,
            @NotNull VatCategory vatCategory) {}

    /** Lần nhận gánh chi phí; {@code amount} để trống ở mọi phần thì hệ thống chia theo {@code basis}. */
    public record LandedCostAllocationRequest(
            @NotNull UUID receiptLineId, @Nullable BigDecimal amount) {}

    /** Một tài sản cố định: mỗi dòng thành một thẻ khi hóa đơn ghi sổ. */
    public record SupplierInvoiceAssetLineRequest(
            @NotBlank @Size(max = 200) String assetName,
            @NotNull UUID assetOrgUnitId,
            @NotBlank @Size(max = 20) String assetAccount,
            @NotBlank @Size(max = 20) String accumulatedAccount,
            @NotBlank @Size(max = 20) String expenseAccount,
            @NotNull Integer usefulLifeMonths,
            @NotNull LocalDate inServiceDate,
            @NotNull BigDecimal amount,
            @NotNull VatCategory vatCategory) {}

    /** Số lượng theo đơn vị cơ sở của mặt hàng; đơn giá trước thuế cho một đơn vị cơ sở. */
    public record SupplierInvoiceLineRequest(
            @NotNull UUID receiptLineId,
            @NotNull BigDecimal quantity,
            @NotNull BigDecimal unitPrice) {}

    public record SupplierInvoiceCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    /** Ngày trống là hôm nay; lý do dài 10–500 ký tự, vào diễn giải của phiếu đảo. */
    public record SupplierInvoiceReverseRequest(
            @Nullable LocalDate docDate,
            @NotBlank @Size(max = 500) String reason) {}

    public record SupplierInvoiceApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record SupplierInvoiceSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            SupplierInvoiceKind kind,
            UUID supplierId,
            @Nullable String invoiceSeries,
            String invoiceNo,
            LocalDate invoiceDate,
            LocalDate dueDate,
            @Nullable BigDecimal totalAmount,
            boolean priceVariance,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}

    public record SupplierInvoiceLineView(
            UUID id,
            int lineNo,
            UUID receiptLineId,
            UUID stockMoveLineId,
            UUID purchaseOrderLineId,
            UUID purchaseOrderId,
            UUID stockMoveId,
            LocalDate receivedOn,
            UUID itemId,
            BigDecimal quantity,
            @Nullable BigDecimal unitPrice,
            @Nullable BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            @Nullable BigDecimal vatAmount,
            @Nullable BigDecimal provisionalAmount,
            @Nullable BigDecimal stockAdjustment,
            @Nullable BigDecimal issuedAdjustment) {}

    public record SupplierInvoiceServiceLineView(
            UUID id,
            int lineNo,
            String description,
            ServiceLinePurpose purpose,
            @Nullable String expenseAccount,
            @Nullable UUID expenseOrgUnitId,
            @Nullable LandedCostBasis basis,
            List<LandedCostAllocationView> allocations,
            @Nullable BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            @Nullable BigDecimal vatAmount) {}

    /** {@code stockAdjustment}: phần vào giá trị tồn, {@code issuedAdjustment}: phần của hàng đã xuất (632); có khi đã duyệt đủ cấp. */
    public record LandedCostAllocationView(
            UUID id,
            UUID receiptLineId,
            UUID purchaseOrderId,
            UUID stockMoveId,
            LocalDate receivedOn,
            UUID itemId,
            @Nullable BigDecimal amount,
            @Nullable BigDecimal stockAdjustment,
            @Nullable BigDecimal issuedAdjustment) {}

    public record SupplierInvoiceAssetLineView(
            UUID id,
            int lineNo,
            String assetName,
            UUID assetOrgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            int usefulLifeMonths,
            LocalDate inServiceDate,
            @Nullable BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            @Nullable BigDecimal vatAmount) {}

    /** {@code warnings}: cảnh báo không chặn của bản chưa duyệt. */
    public record SupplierInvoiceView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            SupplierInvoiceKind kind,
            UUID supplierId,
            @Nullable String invoiceSeries,
            String invoiceNo,
            LocalDate invoiceDate,
            LocalDate dueDate,
            String description,
            boolean priceVariance,
            int extraApprovalLevels,
            @Nullable BigDecimal provisionalAmount,
            @Nullable BigDecimal amount,
            @Nullable BigDecimal vatAmount,
            @Nullable BigDecimal totalAmount,
            List<SupplierInvoiceLineView> lines,
            List<SupplierInvoiceServiceLineView> serviceLines,
            List<SupplierInvoiceAssetLineView> assetLines,
            List<String> warnings,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}
}
