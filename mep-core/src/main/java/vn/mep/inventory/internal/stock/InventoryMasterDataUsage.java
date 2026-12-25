package vn.mep.inventory.internal.stock;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;

/**
 * Kho chặn ngừng dùng mặt hàng, kho, vị trí còn tồn hoặc còn phiếu kho chưa ghi sổ, và chặn đổi nhóm hạch toán của mặt hàng
 * đã có phiếu kho ghi sổ (giá trị tồn đã nằm ở tài khoản của nhóm cũ; thiết kế GĐ 2 mục 3). Đọc trong transaction của người
 * gọi (dòng dữ liệu chủ đã khóa {@code FOR UPDATE}).
 */
@Component
class InventoryMasterDataUsage implements MasterDataUsage {

    private static final String OPEN = "('DRAFT', 'PENDING_APPROVAL', 'APPROVED')";

    private final JdbcClient jdbc;

    InventoryMasterDataUsage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> usages(MasterDataKind kind, UUID id, UsageCheck check) {
        List<String> reasons = new ArrayList<>();
        switch (kind) {
            case ITEM -> {
                if (check == UsageCheck.CHANGE_ACCOUNTING_GROUP) {
                    if (count("""
                            select count(*) from inv.stock_move_line l join inv.stock_move m on m.id = l.stock_move_id
                            where l.item_id = :id and m.status = 'POSTED'
                            """, id) > 0) {
                        reasons.add("Mặt hàng đã có phiếu kho ghi sổ: giá trị tồn đã hạch toán theo nhóm hiện tại.");
                    }
                    return reasons;
                }
                if (onHand("select coalesce(sum(quantity), 0) from inv.stock_balance where item_id = :id", id)) {
                    reasons.add("Mặt hàng còn tồn kho.");
                }
                if (count(
                                "select count(distinct l.stock_move_id) from inv.stock_move_line l join inv.stock_move m"
                                        + " on m.id = l.stock_move_id where l.item_id = :id and m.status in " + OPEN,
                                id)
                        > 0) {
                    reasons.add("Mặt hàng còn phiếu kho chưa ghi sổ.");
                }
                if (count(
                                "select count(distinct l.stock_count_id) from inv.stock_count_line l join inv.stock_count c"
                                        + " on c.id = l.stock_count_id where l.item_id = :id and c.status in " + OPEN,
                                id)
                        > 0) {
                    reasons.add("Mặt hàng còn biên bản kiểm kê chưa ghi sổ.");
                }
            }
            case WAREHOUSE -> {
                if (check != UsageCheck.DEACTIVATE) {
                    return reasons;
                }
                if (onHand("select coalesce(sum(quantity), 0) from inv.stock_balance where warehouse_id = :id", id)) {
                    reasons.add("Kho còn tồn.");
                }
                if (count(
                                "select count(*) from inv.stock_move where (warehouse_id = :id or to_warehouse_id = :id)"
                                        + " and status in " + OPEN,
                                id)
                        > 0) {
                    reasons.add("Kho còn phiếu kho chưa ghi sổ.");
                }
                if (count("select count(*) from inv.stock_count where warehouse_id = :id and status in " + OPEN, id)
                        > 0) {
                    reasons.add("Kho còn biên bản kiểm kê chưa ghi sổ.");
                }
            }
            case LOCATION -> {
                if (check != UsageCheck.DEACTIVATE) {
                    return reasons;
                }
                if (onHand(
                        "select coalesce(sum(quantity), 0) from inv.stock_location_balance where location_id = :id",
                        id)) {
                    reasons.add("Vị trí còn tồn.");
                }
                if (count(
                                "select count(distinct l.stock_move_id) from inv.stock_move_line l join inv.stock_move m"
                                        + " on m.id = l.stock_move_id where (l.location_id = :id or l.to_location_id = :id)"
                                        + " and m.status in " + OPEN,
                                id)
                        > 0) {
                    reasons.add("Vị trí còn phiếu kho chưa ghi sổ.");
                }
                if (count(
                                "select count(distinct l.stock_count_id) from inv.stock_count_line l join inv.stock_count c"
                                        + " on c.id = l.stock_count_id where l.location_id = :id and c.status in "
                                        + OPEN,
                                id)
                        > 0) {
                    reasons.add("Vị trí còn biên bản kiểm kê chưa ghi sổ.");
                }
                if (count("select count(*) from inv.item_warehouse_setting where fixed_location_id = :id", id) > 0) {
                    reasons.add("Vị trí đang là ô cố định của mặt hàng.");
                }
            }
            default -> {
                // Khách hàng, nhà cung cấp: kho không chặn.
            }
        }
        return reasons;
    }

    private long count(String sql, UUID id) {
        return jdbc.sql(sql).param("id", id).query(Long.class).single();
    }

    private boolean onHand(String sql, UUID id) {
        return jdbc.sql(sql).param("id", id).query(BigDecimal.class).single().signum() > 0;
    }
}
