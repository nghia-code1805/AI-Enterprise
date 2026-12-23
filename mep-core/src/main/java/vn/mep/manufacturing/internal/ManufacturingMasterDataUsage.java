package vn.mep.manufacturing.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;

/**
 * Sản xuất chặn ngừng dùng mặt hàng còn trên BOM đang dùng (là sản phẩm hoặc vật tư), và mặt hàng, kho còn trên lệnh sản xuất chưa đóng,
 * kể cả lệnh nháp (thiết kế GĐ 3 mục 4, 5). Đọc trong transaction của người gọi.
 */
@Component
class ManufacturingMasterDataUsage implements MasterDataUsage {

    private final JdbcClient jdbc;

    ManufacturingMasterDataUsage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> usages(MasterDataKind kind, UUID id, UsageCheck check) {
        if (check != UsageCheck.DEACTIVATE) {
            return List.of();
        }
        return switch (kind) {
            case ITEM -> itemUsages(id);
            case WAREHOUSE -> exists("""
                        select exists (select 1 from mfg.production_order o
                            where o.closed_on is null and (o.material_warehouse_id = :id or o.receipt_warehouse_id = :id))
                        """, id) ? List.of("Kho còn trên lệnh sản xuất chưa đóng.") : List.of();
            case CUSTOMER, SUPPLIER, LOCATION -> List.of();
        };
    }

    private List<String> itemUsages(UUID id) {
        List<String> usages = new ArrayList<>();
        if (exists("""
                select exists (
                    select 1 from mfg.bom b where b.item_id = :id and b.status = 'ACTIVE'
                    union all
                    select 1 from mfg.bom_line l join mfg.bom b on b.id = l.bom_id
                    where l.item_id = :id and b.status = 'ACTIVE')
                """, id)) {
            usages.add("Mặt hàng còn trên định mức vật tư (BOM) đang dùng.");
        }
        if (exists("""
                select exists (
                    select 1 from mfg.production_order o where o.item_id = :id and o.closed_on is null
                    union all
                    select 1 from mfg.production_order_material m join mfg.production_order o on o.id = m.production_order_id
                    where m.item_id = :id and o.closed_on is null)
                """, id)) {
            usages.add("Mặt hàng còn trên lệnh sản xuất chưa đóng.");
        }
        return usages;
    }

    private boolean exists(String sql, UUID id) {
        return Boolean.TRUE.equals(
                jdbc.sql(sql).param("id", id).query(Boolean.class).single());
    }
}
