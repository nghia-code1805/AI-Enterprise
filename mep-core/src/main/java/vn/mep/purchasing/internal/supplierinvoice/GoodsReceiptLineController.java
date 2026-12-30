package vn.mep.purchasing.internal.supplierinvoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.purchasing.internal.PriceVisibility;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;
import vn.mep.purchasing.internal.receipt.ReceiptLineState;

/**
 * Dòng nhận hàng của một nhà cung cấp ({@code GET /api/receipt-lines?supplierId=&state=}): không nêu {@code state} thì các dòng còn
 * chưa lập hóa đơn hết, để chọn khi lập hóa đơn mua; nêu thì các dòng đang thiếu đúng bước đó (ADR 0068). Quyền {@code purchasing.supplier-invoice:read}; giá tạm ẩn khi thiếu {@code purchasing.price:read}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/receipt-lines")
public class GoodsReceiptLineController {

    private final SupplierInvoiceService service;

    GoodsReceiptLineController(SupplierInvoiceService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<GoodsReceiptLineView> list(
            @RequestParam(required = false) @Nullable UUID supplierId,
            @RequestParam(required = false) @Nullable UUID purchaseOrderId,
            @RequestParam(required = false) @Nullable ReceiptLineState state,
            @SortableBy(
                            value = {"receivedOn", "createdAt"},
                            defaultSort = "receivedOn,asc")
                    PageQuery pageQuery) {
        boolean price = PriceVisibility.visible();
        Page<GoodsReceiptLine> page = service.receiptLines(supplierId, purchaseOrderId, state, pageQuery.toPageable());
        Map<UUID, VatCategory> taxes = service.vatCategories(page.getContent());
        return PageResult.of(page).map(line -> view(line, taxes.get(line.getPurchaseOrderLineId()), price));
    }

    /**
     * Hàng đã nhận chờ hóa đơn, gom theo nhà cung cấp và đơn vị của kho nhận (một hóa đơn mua chỉ thuộc một đơn vị), chờ lâu nhất trước.
     */
    @GetMapping("/awaiting-invoice")
    public AwaitingInvoicesView awaitingInvoices() {
        SupplierInvoiceService.AwaitingInvoices found = service.awaitingInvoices();
        return new AwaitingInvoicesView(
                found.items().stream()
                        .map(row -> new AwaitingInvoiceView(
                                row.getSupplierId(),
                                row.getOrgUnitId(),
                                row.getReceipts(),
                                row.getLines(),
                                row.getOldest()))
                        .toList(),
                found.more());
    }

    private static GoodsReceiptLineView view(GoodsReceiptLine line, @Nullable VatCategory tax, boolean price) {
        return new GoodsReceiptLineView(
                line.requireId(),
                line.getPurchaseOrderId(),
                line.getPurchaseOrderLineId(),
                line.getStockMoveId(),
                line.getStockMoveLineId(),
                line.getItemId(),
                line.getWarehouseId(),
                line.getOrgUnitId(),
                line.getReceivedOn(),
                line.getBaseQuantity(),
                line.getInvoicedQuantity(),
                line.remainingQuantity(),
                line.getReturnedQuantity(),
                line.getCreditedQuantity(),
                line.state(),
                tax,
                price ? Amounts.divide(line.getAmount(), line.getBaseQuantity(), Amounts.UNIT_PRICE_SCALE) : null,
                price ? line.getAmount() : null,
                price ? line.getInvoicedAmount() : null,
                price ? line.getLandedCostAmount() : null);
    }

    /** {@code remainingQuantity} là số chưa lên hóa đơn; {@code state} trống khi lần nhận đã khép; {@code unitPrice} là đơn giá đơn mua theo đơn vị cơ sở. */
    public record GoodsReceiptLineView(
            UUID id,
            UUID purchaseOrderId,
            UUID purchaseOrderLineId,
            UUID stockMoveId,
            UUID stockMoveLineId,
            UUID itemId,
            UUID warehouseId,
            UUID orgUnitId,
            LocalDate receivedOn,
            BigDecimal baseQuantity,
            BigDecimal invoicedQuantity,
            BigDecimal remainingQuantity,
            BigDecimal returnedQuantity,
            BigDecimal creditedQuantity,
            @Nullable ReceiptLineState state,
            @Nullable VatCategory vatCategory,
            @Nullable BigDecimal unitPrice,
            @Nullable BigDecimal amount,
            @Nullable BigDecimal invoicedAmount,
            @Nullable BigDecimal landedCostAmount) {}

    /** {@code more}: còn nhà cung cấp nữa ngoài danh sách. */
    public record AwaitingInvoicesView(List<AwaitingInvoiceView> items, boolean more) {}

    /** {@code receipts} phiếu nhập, {@code lines} dòng còn chờ; {@code oldest} là ngày nhận sớm nhất. */
    public record AwaitingInvoiceView(UUID supplierId, UUID orgUnitId, long receipts, long lines, LocalDate oldest) {}
}
