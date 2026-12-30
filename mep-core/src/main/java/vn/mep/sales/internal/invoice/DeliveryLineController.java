package vn.mep.sales.internal.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.sales.internal.delivery.DeliveryLine;

/**
 * Dòng giao hàng còn chưa lập hóa đơn hết của một khách hàng ({@code GET /api/delivery-lines?customerId=}), để chọn khi lập hóa đơn bán;
 * quyền kiểm ở {@link SalesInvoiceService}. Không trả giá vốn.
 */
@RestController
@Profile("api")
@RequestMapping("/api/delivery-lines")
public class DeliveryLineController {

    private final SalesInvoiceService service;

    DeliveryLineController(SalesInvoiceService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<DeliveryLineView> list(
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID salesOrderId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @SortableBy(
                            value = {"deliveredOn", "createdAt"},
                            defaultSort = "deliveredOn,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.deliveryLines(customerId, salesOrderId, orgUnitId, pageQuery.toPageable()))
                .map(DeliveryLineController::view);
    }

    /** Hàng đã giao chờ hóa đơn, gom theo khách hàng và đơn vị của đơn bán (một hóa đơn chỉ thuộc một đơn vị), chờ lâu nhất trước. */
    @GetMapping("/awaiting-invoice")
    public AwaitingSalesInvoicesView awaitingInvoices() {
        SalesInvoiceService.AwaitingInvoices found = service.awaitingInvoices();
        return new AwaitingSalesInvoicesView(
                found.items().stream()
                        .map(row -> new AwaitingSalesInvoiceView(
                                row.getCustomerId(),
                                row.getOrgUnitId(),
                                row.getDeliveries(),
                                row.getLines(),
                                row.getOldest()))
                        .toList(),
                found.more());
    }

    private static DeliveryLineView view(SalesInvoiceService.DeliveryRow row) {
        DeliveryLine line = row.line();
        return new DeliveryLineView(
                line.requireId(),
                line.getSalesOrderId(),
                line.getSalesOrderLineId(),
                line.getStockMoveId(),
                line.getItemId(),
                line.getWarehouseId(),
                row.orderLine().orgUnitId(),
                line.getDeliveredOn(),
                line.getBaseQuantity(),
                line.getInvoicedQuantity(),
                line.remainingQuantity(),
                row.orderLine().unitPrice(),
                row.orderLine().vatCategory());
    }

    /** Số lượng và đơn giá (trước thuế, sau chiết khấu) theo đơn vị cơ sở; {@code orgUnitId} là đơn vị của đơn bán. */
    public record DeliveryLineView(
            UUID id,
            UUID salesOrderId,
            UUID salesOrderLineId,
            UUID stockMoveId,
            UUID itemId,
            UUID warehouseId,
            UUID orgUnitId,
            LocalDate deliveredOn,
            BigDecimal baseQuantity,
            BigDecimal invoicedQuantity,
            BigDecimal remainingQuantity,
            BigDecimal unitPrice,
            VatCategory vatCategory) {}

    /** {@code more}: còn khách hàng nữa ngoài danh sách. */
    public record AwaitingSalesInvoicesView(List<AwaitingSalesInvoiceView> items, boolean more) {}

    /** {@code deliveries} phiếu xuất, {@code lines} dòng còn chờ; {@code oldest} là ngày giao sớm nhất. */
    public record AwaitingSalesInvoiceView(
            UUID customerId, UUID orgUnitId, long deliveries, long lines, LocalDate oldest) {}
}
