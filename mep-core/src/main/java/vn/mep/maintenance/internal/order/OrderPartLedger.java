package vn.mep.maintenance.internal.order;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Số phụ tùng đã xuất của phiếu bảo trì: nơi duy nhất ghi {@code mnt.order_part_issue} (chỉ thêm) và hai cột số đã xuất của
 * {@code mnt.order_part}. Đọc bằng JDBC để thấy số mới nhất dưới khóa, không phải bản đã nạp của Hibernate. Người gọi đã giữ
 * {@code MaintenanceLock}.
 */
@Component
class OrderPartLedger {

    private final JdbcClient jdbc;
    private final Clock clock;

    OrderPartLedger(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Dòng phụ tùng đang dùng và số còn được xuất. */
    record Remaining(UUID partId, UUID itemId, BigDecimal quantity, String expenseAccount) {}

    @Transactional(propagation = Propagation.MANDATORY)
    List<Remaining> remaining(UUID orderId) {
        return jdbc.sql("""
                        select id, item_id, quantity - issued_quantity as remaining, coalesce(expense_account, '') as expense_account
                        from mnt.order_part where maintenance_order_id = :order and quantity > 0 order by line_no
                        """)
                .param("order", orderId)
                .query((rs, row) -> new Remaining(
                        rs.getObject("id", UUID.class),
                        rs.getObject("item_id", UUID.class),
                        rs.getBigDecimal("remaining"),
                        rs.getString("expense_account")))
                .list();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    boolean anyIssued(UUID orderId) {
        return Boolean.TRUE.equals(jdbc.sql(
                        "select exists (select 1 from mnt.order_part where maintenance_order_id = :order and issued_quantity > 0)")
                .param("order", orderId)
                .query(Boolean.class)
                .single());
    }

    /** Cộng một dòng phiếu kho vừa ghi sổ; phiếu đảo truyền số âm. */
    @Transactional(propagation = Propagation.MANDATORY)
    void add(
            UUID orderId,
            UUID partId,
            UUID stockMoveId,
            UUID stockMoveLineId,
            LocalDate on,
            BigDecimal quantity,
            BigDecimal amount) {
        jdbc.sql("""
                        insert into mnt.order_part_issue (id, tenant_id, maintenance_order_id, order_part_id, stock_move_id,
                            stock_move_line_id, issued_on, base_quantity, amount, created_at, created_by)
                        values (:id, :tenant, :order, :part, :move, :moveLine, :on, :quantity, :amount, :now, :by)
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("order", orderId)
                .param("part", partId)
                .param("move", stockMoveId)
                .param("moveLine", stockMoveLineId)
                .param("on", on)
                .param("quantity", quantity)
                .param("amount", amount)
                .param("now", Timestamp.from(clock.instant()))
                .param("by", TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID))
                .update();
        int updated = jdbc.sql("""
                        update mnt.order_part set issued_quantity = issued_quantity + :quantity, issued_amount = issued_amount + :amount
                        where id = :part and maintenance_order_id = :order
                        """)
                .param("quantity", quantity)
                .param("amount", amount)
                .param("part", partId)
                .param("order", orderId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Mất dòng phụ tùng " + partId + " của phiếu bảo trì " + orderId);
        }
    }
}
