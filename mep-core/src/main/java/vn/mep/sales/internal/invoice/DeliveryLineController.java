package vn.mep.sales.internal.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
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
            @RequestParam UUID customerId,
            @SortableBy(
                            value = {"deliveredOn", "createdAt"},
                            defaultSort = "deliveredOn,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.openDeliveryLines(customerId, pageQuery.toPageable()))
                .map(DeliveryLineController::view);
    }

    private static DeliveryLineView view(DeliveryLine line) {
        return new DeliveryLineView(
                line.requireId(),
                line.getSalesOrderId(),
                line.getSalesOrderLineId(),
                line.getStockMoveId(),
                line.getItemId(),
                line.getWarehouseId(),
                line.getDeliveredOn(),
                line.getBaseQuantity(),
                line.getInvoicedQuantity(),
                line.remainingQuantity());
    }

    /** Số lượng theo đơn vị cơ sở. */
    public record DeliveryLineView(
            UUID id,
            UUID salesOrderId,
            UUID salesOrderLineId,
            UUID stockMoveId,
            UUID itemId,
            UUID warehouseId,
            LocalDate deliveredOn,
            BigDecimal baseQuantity,
            BigDecimal invoicedQuantity,
            BigDecimal remainingQuantity) {}
}
