package vn.mep.purchasing.internal.supplierinvoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.purchasing.internal.PriceVisibility;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;

/**
 * Dòng nhận hàng còn chưa lập hóa đơn hết của một nhà cung cấp ({@code GET /api/receipt-lines?supplierId=}), để chọn khi lập
 * hóa đơn mua. Quyền {@code purchasing.supplier-invoice:read}; giá tạm ẩn khi thiếu {@code purchasing.price:read}.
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
            @RequestParam UUID supplierId,
            @SortableBy(
                            value = {"receivedOn", "createdAt"},
                            defaultSort = "receivedOn,asc")
                    PageQuery pageQuery) {
        boolean price = PriceVisibility.visible();
        return PageResult.of(service.openReceiptLines(supplierId, pageQuery.toPageable()))
                .map(line -> view(line, price));
    }

    private static GoodsReceiptLineView view(GoodsReceiptLine line, boolean price) {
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
                price ? line.getAmount() : null,
                price ? line.getInvoicedAmount() : null);
    }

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
            @Nullable BigDecimal amount,
            @Nullable BigDecimal invoicedAmount) {}
}
