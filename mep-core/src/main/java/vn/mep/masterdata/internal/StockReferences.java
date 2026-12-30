package vn.mep.masterdata.internal;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.BarcodeInfo;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.StorageLocation;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.kernel.DataScope;

/**
 * Đọc mặt hàng, kho, vị trí và quy đổi đơn vị cho module nghiệp vụ (phiếu kho, đơn mua, đơn bán; GĐ 2), qua
 * {@code MasterDataApi}. Tham gia transaction của người gọi và đọc {@code FOR SHARE} (không {@code readOnly}: PostgreSQL từ
 * chối khóa trong transaction chỉ đọc), nên ngừng dùng bản ghi (khóa {@code FOR UPDATE} rồi hỏi {@code MasterDataUsage})
 * chờ người đang ghi chứng từ cho nó và ngược lại.
 */
@Component
public class StockReferences {

    private static final RowMapper<ItemInfo> ITEM = (rs, n) -> new ItemInfo(
            rs.getObject("id", UUID.class),
            rs.getString("code"),
            rs.getString("name"),
            AccountingGroup.valueOf(rs.getString("accounting_group")),
            rs.getObject("base_uom_id", UUID.class),
            ItemTracking.valueOf(rs.getString("tracking")),
            rs.getBoolean("has_expiry"),
            !"SERVICE".equals(rs.getString("item_type")),
            MasterStatus.ACTIVE.name().equals(rs.getString("status")),
            VatCategory.valueOf(rs.getString("vat_category")));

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
                        """).param("id", itemId).query(ITEM).optional();
    }

    @Transactional
    public Map<UUID, ItemInfo> items(Collection<UUID> itemIds) {
        Map<UUID, ItemInfo> items = new HashMap<>();
        if (itemIds.isEmpty()) {
            return items;
        }
        jdbc.sql("""
                        select id, code, name, item_type, accounting_group, base_uom_id, tracking, has_expiry, status,
                            vat_category
                        from md.item where id = any(:ids)
                        """)
                .param("ids", itemIds.toArray(UUID[]::new))
                .query(ITEM)
                .list()
                .forEach(item -> items.put(item.id(), item));
        return items;
    }

    @Transactional
    public Optional<BarcodeInfo> barcode(String code) {
        return jdbc.sql("select item_id, uom_id from md.item_barcode where code = :code and status = 'ACTIVE'")
                .param("code", code)
                .query((rs, n) ->
                        new BarcodeInfo(rs.getObject("item_id", UUID.class), rs.getObject("uom_id", UUID.class)))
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

    @Transactional(readOnly = true)
    public List<WarehouseInfo> warehousesWithin(DataScope scope) {
        Set<UUID> units = scope.units();
        if (units != null && units.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select id, code, warehouse_type, org_unit_id, status from md.warehouse"
                        + (units == null ? "" : " where org_unit_id in (:units)") + " order by code")
                .params(units == null ? Map.of() : Map.of("units", units))
                .query(StockReferences::warehouseOf)
                .list();
    }

    @Transactional(readOnly = true)
    public Map<UUID, WarehouseInfo> warehouses(Collection<UUID> warehouseIds) {
        Map<UUID, WarehouseInfo> found = new HashMap<>();
        jdbc.sql("select id, code, warehouse_type, org_unit_id, status from md.warehouse where id = any(:ids)")
                .param("ids", warehouseIds.toArray(UUID[]::new))
                .query(StockReferences::warehouseOf)
                .list()
                .forEach(warehouse -> found.put(warehouse.id(), warehouse));
        return found;
    }

    private static WarehouseInfo warehouseOf(ResultSet rs, int row) throws SQLException {
        return new WarehouseInfo(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                WarehouseType.valueOf(rs.getString("warehouse_type")),
                rs.getObject("org_unit_id", UUID.class),
                MasterStatus.ACTIVE.name().equals(rs.getString("status")));
    }

    @Transactional
    public boolean workshopUsable(UUID orgUnitId) {
        return !jdbc.sql("""
                        select 1 from md.org_unit where id = :id and unit_type = 'WORKSHOP' and status = 'ACTIVE' for share
                        """).param("id", orgUnitId).query(Integer.class).list().isEmpty();
    }

    /** Mỗi đơn vị kèm chính nó và mọi đơn vị bên dưới, ở mọi trạng thái. */
    @Transactional
    public Map<UUID, Set<UUID>> orgUnitsWithin(Collection<UUID> rootIds) {
        Map<UUID, Set<UUID>> within = new HashMap<>();
        if (rootIds.isEmpty()) {
            return within;
        }
        jdbc.sql("""
                        with recursive down as (
                            select id as root_id, id from md.org_unit where id in (:roots)
                            union
                            select down.root_id, child.id from md.org_unit child join down on child.parent_id = down.id
                        )
                        select root_id, id from down
                        """).param("roots", Set.copyOf(rootIds)).query(rs -> {
            within.computeIfAbsent(rs.getObject("root_id", UUID.class), root -> new HashSet<>())
                    .add(rs.getObject("id", UUID.class));
        });
        return within;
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

    /** Cây vị trí sâu tối đa ba cấp (khu, kệ, ô), nên đường dẫn mã chỉ cần nối hai cấp cha. */
    @Transactional
    public List<StorageLocation> storageLocations(UUID warehouseId) {
        return jdbc.sql("""
                        select l.id, l.parent_id, l.code, l.name, l.status,
                            l.status = 'ACTIVE' and not exists (
                                select 1 from md.location child where child.parent_id = l.id and child.status = 'ACTIVE') as bin
                        from md.location l
                        left join md.location parent on parent.id = l.parent_id
                        left join md.location root on root.id = parent.parent_id
                        where l.warehouse_id = :warehouse
                        order by l.pick_order nulls last,
                            lower(concat_ws('/', root.code, parent.code, l.code)) collate "C", l.id
                        """)
                .param("warehouse", warehouseId)
                .query((rs, n) -> new StorageLocation(
                        rs.getObject("id", UUID.class),
                        rs.getObject("parent_id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        MasterStatus.ACTIVE.name().equals(rs.getString("status")),
                        rs.getBoolean("bin")))
                .list();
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

    @Transactional
    public Optional<UUID> itemIdByCode(String code) {
        return idByCode("select id from md.item where lower(code) = lower(:code)", code);
    }

    @Transactional
    public Optional<UUID> warehouseIdByCode(String code) {
        return idByCode("select id from md.warehouse where lower(code) = lower(:code)", code);
    }

    @Transactional
    public Optional<UUID> uomIdByCode(String code) {
        return idByCode("select id from md.uom where lower(code) = lower(:code)", code);
    }

    @Transactional
    public Optional<UUID> locationIdByCode(UUID warehouseId, String code) {
        return jdbc.sql("select id from md.location where warehouse_id = :warehouse and lower(code) = lower(:code)")
                .param("warehouse", warehouseId)
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    @Transactional
    public Map<UUID, AccountingGroup> accountingGroups(Collection<UUID> itemIds) {
        Map<UUID, AccountingGroup> groups = new HashMap<>();
        if (itemIds.isEmpty()) {
            return groups;
        }
        jdbc.sql("select id, accounting_group from md.item where id = any(:ids)")
                .param("ids", itemIds.toArray(UUID[]::new))
                .query(rs -> {
                    groups.put(
                            rs.getObject("id", UUID.class), AccountingGroup.valueOf(rs.getString("accounting_group")));
                });
        return groups;
    }

    private Optional<UUID> idByCode(String sql, String code) {
        return jdbc.sql(sql).param("code", code).query(UUID.class).optional();
    }
}
