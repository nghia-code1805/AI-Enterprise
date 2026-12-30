package vn.mep.sales.internal.order;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;

/** Phần của đơn bán mà hóa đơn bán cần: khách hàng, đơn vị, giá của dòng, khóa đơn và số đã lập hóa đơn. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class InvoiceableOrders {

    private final JdbcClient jdbc;
    private final SalesOrderRepository orders;
    private final OrderLineCounters counters;

    InvoiceableOrders(JdbcClient jdbc, SalesOrderRepository orders, OrderLineCounters counters) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.counters = counters;
    }

    /**
     * Dòng đơn bán đã giao.
     *
     * @param baseQuantity số đặt theo đơn vị cơ sở
     * @param amount       thành tiền của cả dòng sau chiết khấu, trước thuế
     */
    public record OrderLine(
            UUID orderId,
            UUID orderLineId,
            UUID customerId,
            UUID orgUnitId,
            BigDecimal baseQuantity,
            BigDecimal amount,
            VatCategory vatCategory) {

        /** Đơn giá sau chiết khấu, trước thuế, theo đơn vị cơ sở. */
        public BigDecimal unitPrice() {
            return Amounts.divide(amount, baseQuantity, Amounts.UNIT_PRICE_SCALE);
        }
    }

    /** Các dòng đơn bán theo id dòng. */
    public Map<UUID, OrderLine> lines(Collection<UUID> orderLineIds) {
        Map<UUID, OrderLine> found = new HashMap<>();
        if (orderLineIds.isEmpty()) {
            return found;
        }
        jdbc.sql("""
                        select l.id, l.sales_order_id, o.customer_id, o.org_unit_id, l.base_quantity, l.amount, l.vat_category
                        from sal.sales_order_line l join sal.sales_order o on o.id = l.sales_order_id
                        where l.id in (:ids)
                        """)
                .param("ids", orderLineIds)
                .query((rs, row) -> new OrderLine(
                        rs.getObject("sales_order_id", UUID.class),
                        rs.getObject("id", UUID.class),
                        rs.getObject("customer_id", UUID.class),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getBigDecimal("base_quantity"),
                        rs.getBigDecimal("amount"),
                        VatCategory.valueOf(rs.getString("vat_category"))))
                .list()
                .forEach(line -> found.put(line.orderLineId(), line));
        return found;
    }

    /** Khóa các đơn {@code FOR UPDATE} theo id tăng dần: cùng thứ tự với giao hàng (đơn bán rồi dòng giao hàng). */
    public void lock(Collection<UUID> orderIds) {
        for (UUID orderId : new TreeSet<>(orderIds)) {
            orders.findForUpdate(orderId);
        }
    }

    /** Cộng số đã lập hóa đơn của dòng đơn; người gọi giữ khóa của đơn. */
    public void addInvoiced(UUID orderLineId, BigDecimal quantity) {
        counters.addInvoiced(orderLineId, quantity);
    }
}
