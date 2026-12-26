package vn.mep.purchasing.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;

/**
 * Mua hàng chặn ngừng dùng nhà cung cấp, mặt hàng, kho còn việc dở (thiết kế GĐ 2 mục 2.6): đơn mua chưa nhận đủ và chưa đóng, hàng đã
 * nhận chưa có hóa đơn (ngừng dùng nhà cung cấp lúc này thì không lập được hóa đơn, số dư 3388 bị treo), hóa đơn mua chưa ghi sổ, yêu cầu
 * báo giá đang mở. Đọc trong transaction của người gọi. Đổi nhóm hạch toán không bị mua hàng chặn: kho đã chặn.
 */
@Component
class PurchasingMasterDataUsage implements MasterDataUsage {

    private static final String OPEN_ORDER = """
            (o.status in ('DRAFT', 'PENDING_APPROVAL') or (o.status = 'APPROVED' and o.closed_at is null and exists (
                select 1 from pur.purchase_order_line r where r.purchase_order_id = o.id
                    and r.received_quantity + r.rejected_quantity < r.base_quantity)))
            """;

    private final JdbcClient jdbc;

    PurchasingMasterDataUsage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> usages(MasterDataKind kind, UUID id, UsageCheck check) {
        List<String> reasons = new ArrayList<>();
        if (check != UsageCheck.DEACTIVATE) {
            return reasons;
        }
        switch (kind) {
            case SUPPLIER -> {
                if (exists("select 1 from pur.purchase_order o where o.supplier_id = :id and " + OPEN_ORDER, id)) {
                    reasons.add("Nhà cung cấp còn đơn mua chưa nhận đủ và chưa đóng.");
                }
                if (exists("""
                        select 1 from pur.receipt_line l
                            join pur.purchase_order_line p on p.id = l.purchase_order_line_id
                            join pur.purchase_order o on o.id = p.purchase_order_id
                        where o.supplier_id = :id and not l.reversed
                          and l.base_quantity - l.returned_quantity > l.invoiced_quantity - l.credited_quantity
                        """, id)) {
                    reasons.add("Nhà cung cấp còn hàng đã nhận chưa có hóa đơn.");
                }
                if (exists("""
                        select 1 from pur.receipt_line l
                            join pur.purchase_order_line p on p.id = l.purchase_order_line_id
                            join pur.purchase_order o on o.id = p.purchase_order_id
                        where o.supplier_id = :id and not l.reversed
                          and l.base_quantity - l.returned_quantity < l.invoiced_quantity - l.credited_quantity
                        """, id)) {
                    reasons.add("Nhà cung cấp còn hàng đã trả chưa có hóa đơn điều chỉnh.");
                }
                if (exists(
                        "select 1 from pur.supplier_credit_note where supplier_id = :id and status <> 'POSTED'", id)) {
                    reasons.add("Nhà cung cấp còn chứng từ giảm công nợ chưa ghi sổ.");
                }
                if (exists("select 1 from pur.supplier_invoice where supplier_id = :id and status <> 'POSTED'", id)) {
                    reasons.add("Nhà cung cấp còn hóa đơn mua chưa ghi sổ.");
                }
                if (exists("""
                        select 1 from pur.rfq_supplier s join pur.rfq r on r.id = s.rfq_id
                        where s.supplier_id = :id and r.status = 'OPEN'
                        """, id)) {
                    reasons.add("Nhà cung cấp còn trong yêu cầu báo giá đang mở.");
                }
            }
            case ITEM -> {
                if (exists(
                        "select 1 from pur.purchase_order_line l join pur.purchase_order o on o.id = l.purchase_order_id"
                                + " where l.item_id = :id and " + OPEN_ORDER,
                        id)) {
                    reasons.add("Mặt hàng còn trên đơn mua chưa nhận đủ và chưa đóng.");
                }
                if (exists("""
                        select 1 from pur.rfq_line l join pur.rfq r on r.id = l.rfq_id
                        where l.item_id = :id and r.status = 'OPEN'
                        """, id)) {
                    reasons.add("Mặt hàng còn trong yêu cầu báo giá đang mở.");
                }
            }
            case WAREHOUSE -> {
                if (exists("select 1 from pur.purchase_order o where o.warehouse_id = :id and " + OPEN_ORDER, id)) {
                    reasons.add("Kho là kho nhận của đơn mua chưa nhận đủ và chưa đóng.");
                }
            }
            default -> {
                // Khách hàng, vị trí: mua hàng không chặn.
            }
        }
        return reasons;
    }

    private boolean exists(String sql, UUID id) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (" + sql + ")")
                .param("id", id)
                .query(Boolean.class)
                .single());
    }
}
