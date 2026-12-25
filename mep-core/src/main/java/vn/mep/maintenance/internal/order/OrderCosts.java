package vn.mep.maintenance.internal.order;

import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.CurrentUser;

/**
 * Chi phí của phiếu bảo trì (thiết kế GĐ 5 lát 4 mục 6.4): phụ tùng đã xuất cộng dịch vụ đã gắn, trước thuế. Tiền công thợ trong doanh nghiệp
 * không gồm (TK-58). Số tiền là giá vốn nên chỉ hiện với người giữ {@value #PERMISSION}.
 */
@Component
public class OrderCosts {

    static final String PERMISSION = "inventory.cost:read";

    private final JdbcClient jdbc;

    OrderCosts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Cost(BigDecimal parts, BigDecimal services) {

        BigDecimal total() {
            return parts.add(services);
        }
    }

    static boolean visible() {
        return CurrentUser.current().map(user -> user.hasPermission(PERMISSION)).orElse(false);
    }

    /** Trống khi người dùng không được xem giá vốn. */
    @Transactional(readOnly = true)
    public @Nullable Cost visibleCost(UUID orderId) {
        if (!visible()) {
            return null;
        }
        return jdbc.sql("""
                        select (select coalesce(sum(amount), 0) from mnt.order_part_issue where maintenance_order_id = :order) as parts,
                            (select coalesce(sum(amount), 0) from mnt.order_service
                                where maintenance_order_id = :order and removed_at is null) as services
                        """)
                .param("order", orderId)
                .query((rs, row) -> new Cost(rs.getBigDecimal("parts"), rs.getBigDecimal("services")))
                .single();
    }
}
