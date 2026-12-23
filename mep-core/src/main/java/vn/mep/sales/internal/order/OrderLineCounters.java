package vn.mep.sales.internal.order;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi và đọc các cột theo dõi của dòng đơn bán ({@code reserved_quantity}, {@code delivered_quantity},
 * {@code invoiced_quantity}) bằng JDBC (thiết kế GĐ 2 mục 6.3, 6.4): thực thể khai {@code updatable = false} để listener của khung
 * không ghi dòng {@code EDIT} vào lịch sử của đơn đã duyệt (như dòng đơn mua, không đổi phiên bản hay dấu vết sửa của dòng).
 * Người gọi giữ khóa {@code FOR UPDATE} của đơn bán.
 */
@Component
class OrderLineCounters {

    private final JdbcClient jdbc;

    OrderLineCounters(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Số theo dõi của một dòng, đọc mới. */
    record Counters(
            UUID lineId,
            UUID itemId,
            BigDecimal baseQuantity,
            BigDecimal reservedQuantity,
            BigDecimal deliveredQuantity,
            BigDecimal invoicedQuantity) {}

    @Transactional(propagation = Propagation.MANDATORY)
    List<Counters> of(UUID orderId) {
        return jdbc.sql("""
                        select id, item_id, base_quantity, reserved_quantity, delivered_quantity, invoiced_quantity
                        from sal.sales_order_line where sales_order_id = :order order by line_no
                        """)
                .param("order", orderId)
                .query((rs, row) -> new Counters(
                        rs.getObject("id", UUID.class),
                        rs.getObject("item_id", UUID.class),
                        rs.getBigDecimal("base_quantity"),
                        rs.getBigDecimal("reserved_quantity"),
                        rs.getBigDecimal("delivered_quantity"),
                        rs.getBigDecimal("invoiced_quantity")))
                .list();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void setReserved(UUID lineId, BigDecimal quantity) {
        update("reserved_quantity = :quantity", lineId, quantity);
    }

    /** Đóng đơn: không còn giữ gì. */
    @Transactional(propagation = Propagation.MANDATORY)
    void clearReserved(UUID orderId) {
        jdbc.sql("""
                        update sal.sales_order_line set reserved_quantity = 0
                        where sales_order_id = :order and reserved_quantity <> 0
                        """).param("order", orderId).update();
    }

    /**
     * Phiếu xuất ghi sổ: cộng số đã giao và trừ phần giữ hàng vừa được nhả (bằng số xuất, không quá phần đang giữ, như
     * {@code StockLedger.consumeReservation}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void addDelivered(UUID lineId, BigDecimal quantity) {
        update(
                "delivered_quantity = delivered_quantity + :quantity,"
                        + " reserved_quantity = greatest(reserved_quantity - :quantity, 0)",
                lineId,
                quantity);
    }

    /** Phiếu đảo của phiếu xuất ghi sổ: trừ số đã giao (phần giữ hàng đã nhả không giữ lại). */
    @Transactional(propagation = Propagation.MANDATORY)
    void subtractDelivered(UUID lineId, BigDecimal quantity) {
        update("delivered_quantity = delivered_quantity - :quantity", lineId, quantity);
    }

    /** Hóa đơn bán duyệt đủ cấp: cộng số đã lập hóa đơn. */
    @Transactional(propagation = Propagation.MANDATORY)
    void addInvoiced(UUID lineId, BigDecimal quantity) {
        update("invoiced_quantity = invoiced_quantity + :quantity", lineId, quantity);
    }

    private void update(String assignments, UUID lineId, BigDecimal quantity) {
        int updated = jdbc.sql("update sal.sales_order_line set " + assignments + " where id = :id")
                .param("quantity", quantity)
                .param("id", lineId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Không có dòng đơn bán " + lineId);
        }
    }
}
