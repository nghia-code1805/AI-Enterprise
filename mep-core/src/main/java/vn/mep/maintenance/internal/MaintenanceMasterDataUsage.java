package vn.mep.maintenance.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;

/** Bảo trì chặn ngừng dùng mặt hàng, kho còn trên phiếu đang mở hoặc kế hoạch đang dùng. Đọc trong transaction của người gọi. */
@Component
class MaintenanceMasterDataUsage implements MasterDataUsage {

    private final JdbcClient jdbc;

    MaintenanceMasterDataUsage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> usages(MasterDataKind kind, UUID id, UsageCheck check) {
        if (check != UsageCheck.DEACTIVATE) {
            return List.of();
        }
        return switch (kind) {
            case ITEM ->
                exists("""
                        select exists (
                            select 1 from mnt.order_part p join mnt.maintenance_order o on o.id = p.maintenance_order_id
                            where p.item_id = :id and p.quantity > 0 and o.status = 'OPEN'
                            union all
                            select 1 from mnt.maintenance_plan_part p join mnt.maintenance_plan k on k.id = p.maintenance_plan_id
                            where p.item_id = :id and p.quantity > 0 and k.status = 'ACTIVE')
                        """, id)
                        ? List.of("Mặt hàng còn là phụ tùng của phiếu bảo trì đang mở hoặc kế hoạch đang dùng.")
                        : List.of();
            case WAREHOUSE ->
                exists("""
                        select exists (
                            select 1 from mnt.maintenance_order o where o.parts_warehouse_id = :id and o.status = 'OPEN'
                            union all
                            select 1 from mnt.maintenance_plan k where k.parts_warehouse_id = :id and k.status = 'ACTIVE')
                        """, id)
                        ? List.of("Kho còn cấp phụ tùng cho phiếu bảo trì đang mở hoặc kế hoạch đang dùng.")
                        : List.of();
            case CUSTOMER, SUPPLIER, LOCATION -> List.of();
        };
    }

    private boolean exists(String sql, UUID id) {
        return Boolean.TRUE.equals(
                jdbc.sql(sql).param("id", id).query(Boolean.class).single());
    }
}
