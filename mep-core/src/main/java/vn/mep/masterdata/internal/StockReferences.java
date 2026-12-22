package vn.mep.masterdata.internal;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;

/**
 * Đọc mặt hàng, kho, vị trí và quy đổi đơn vị cho module nghiệp vụ (phiếu kho, đơn mua, đơn bán; GĐ 2), qua
 * {@code MasterDataApi}. Tham gia transaction của người gọi và đọc {@code FOR SHARE} (không {@code readOnly}: PostgreSQL từ
 * chối khóa trong transaction chỉ đọc), nên ngừng dùng bản ghi (khóa {@code FOR UPDATE} rồi hỏi {@code MasterDataUsage})
 * chờ người đang ghi chứng từ cho nó và ngược lại.
 */
@Component
public class StockReferences {

    private final JdbcClient jdbc;

    StockReferences(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Optional<ItemInfo> item(UUID itemId) {
        return jdbc.sql("""
                        select id, code, name, item_type, accounting_group, base_uom_id, tracking, has_expiry, status,
                            vat_category
                        from md.item where id = :id for share
                        """)
                .param("id", itemId)
                .query((rs, n) -> new ItemInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        AccountingGroup.valueOf(rs.getString("accounting_group")),
                        rs.getObject("base_uom_id", UUID.class),
                        ItemTracking.valueOf(rs.getString("tracking")),
                        rs.getBoolean("has_expiry"),
                        !"SERVICE".equals(rs.getString("item_type")),
                        MasterStatus.ACTIVE.name().equals(rs.getString("status")),
                        VatCategory.valueOf(rs.getString("vat_category"))))
                .optional();
    }

    @Transactional
    public Optional<WarehouseInfo> warehouse(UUID warehouseId) {
        return jdbc.sql(
                        "select id, code, warehouse_type, org_unit_id, status from md.warehouse where id = :id for share")
                .param("id", warehouseId)
                .query((rs, n) -> new WarehouseInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        WarehouseType.valueOf(rs.getString("warehouse_type")),
                        rs.getObject("org_unit_id", UUID.class),
                        MasterStatus.ACTIVE.name().equals(rs.getString("status"))))
                .optional();
    }

    @Transactional
    public Optional<LocationInfo> location(UUID locationId) {
        return jdbc.sql("select id, warehouse_id, code, status from md.location where id = :id for share")
                .param("id", locationId)
                .query((rs, n) -> new LocationInfo(
                        rs.getObject("id", UUID.class),
                        rs.getObject("warehouse_id", UUID.class),
                        rs.getString("code"),
                        MasterStatus.ACTIVE.name().equals(rs.getString("status"))))
                .optional();
    }

    @Transactional
    public Optional<BigDecimal> uomFactor(UUID itemId, UUID uomId) {
        Optional<UUID> base = jdbc.sql("select base_uom_id from md.item where id = :id")
                .param("id", itemId)
                .query(UUID.class)
                .optional();
        if (base.isEmpty()) {
            return Optional.empty();
        }
        if (base.get().equals(uomId)) {
            return Optional.of(BigDecimal.ONE);
        }
        return jdbc.sql("""
                        select factor from md.uom_conversion
                        where item_id = :item and uom_id = :uom and status = :status for share
                        """)
                .param("item", itemId)
                .param("uom", uomId)
                .param("status", MasterStatus.ACTIVE.name())
                .query(BigDecimal.class)
                .optional();
    }
}
