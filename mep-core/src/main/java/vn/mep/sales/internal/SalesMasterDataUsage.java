package vn.mep.sales.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;

/**
 * Bán hàng chặn ngừng dùng khách hàng, mặt hàng, kho còn trên đơn bán chưa đóng (nháp, chờ duyệt, hoặc đã duyệt chưa đóng) và
 * khách hàng còn báo giá chưa duyệt xong (thiết kế GĐ 2 mục 3). Đọc trong transaction của người gọi (dòng dữ liệu chủ đã khóa
 * {@code FOR UPDATE}). Đổi nhóm hạch toán không bị bán hàng chặn: giá vốn do kho tính.
 */
@Component
class SalesMasterDataUsage implements MasterDataUsage {

    private static final String OPEN_ORDER =
            "(o.status in ('DRAFT', 'PENDING_APPROVAL') or (o.status = 'APPROVED' and o.closed_at is null))";

    private final JdbcClient jdbc;

    SalesMasterDataUsage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> usages(MasterDataKind kind, UUID id, UsageCheck check) {
        List<String> reasons = new ArrayList<>();
        if (check != UsageCheck.DEACTIVATE) {
            return reasons;
        }
        switch (kind) {
            case CUSTOMER -> {
                if (count("select count(*) from sal.sales_order o where o.customer_id = :id and " + OPEN_ORDER, id)
                        > 0) {
                    reasons.add("Khách hàng còn đơn bán chưa đóng.");
                }
                if (count(
                                "select count(*) from sal.quotation where customer_id = :id"
                                        + " and status in ('DRAFT', 'PENDING_APPROVAL')",
                                id)
                        > 0) {
                    reasons.add("Khách hàng còn báo giá chưa duyệt xong.");
                }
                if (count(
                                "select count(*) from sal.invoice where customer_id = :id and status <> 'POSTED'"
                                        + " and cancelled_at is null",
                                id)
                        > 0) {
                    reasons.add("Khách hàng còn hóa đơn bán chưa ghi sổ.");
                }
                if (count(
                                "select count(*) from sal.sales_return where customer_id = :id and status <> 'POSTED'"
                                        + " and cancelled_at is null",
                                id)
                        > 0) {
                    reasons.add("Khách hàng còn chứng từ trả lại chưa ghi sổ.");
                }
            }
            case ITEM -> {
                if (count(
                                "select count(distinct o.id) from sal.sales_order_line l join sal.sales_order o"
                                        + " on o.id = l.sales_order_id where l.item_id = :id and " + OPEN_ORDER,
                                id)
                        > 0) {
                    reasons.add("Mặt hàng còn trên đơn bán chưa đóng.");
                }
            }
            case WAREHOUSE -> {
                if (count("select count(*) from sal.sales_order o where o.warehouse_id = :id and " + OPEN_ORDER, id)
                        > 0) {
                    reasons.add("Kho là kho xuất của đơn bán chưa đóng.");
                }
            }
            default -> {
                // Nhà cung cấp, vị trí: bán hàng không chặn.
            }
        }
        return reasons;
    }

    private long count(String sql, UUID id) {
        return jdbc.sql(sql).param("id", id).query(Long.class).single();
    }
}
