package vn.mep.manufacturing.internal.mrp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.manufacturing.internal.planning.ProcurementType;
import vn.mep.purchasing.PurchasingApi;

/**
 * Gom đầu vào của {@link MrpCalculator}: vài truy vấn cho cả doanh nghiệp, không truy vấn theo từng mặt hàng. Lệnh sản xuất tính cả lệnh nháp
 * và chờ duyệt (cả sản phẩm sẽ nhập lẫn vật tư sẽ dùng), như hàng đang mua, để đề xuất vừa chuyển đổi không bị đề xuất lại.
 */
@Component
class MrpInputs {

    private final JdbcClient jdbc;
    private final InventoryApi inventory;
    private final PurchasingApi purchasing;

    MrpInputs(JdbcClient jdbc, InventoryApi inventory, PurchasingApi purchasing) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.purchasing = purchasing;
    }

    private record VersionRow(UUID id, UUID itemId, LocalDate effectiveFrom, BigDecimal outputQuantity) {}

    private record MaterialRow(UUID bomId, MrpCalculator.Material material) {}

    @Transactional(propagation = Propagation.MANDATORY)
    MrpCalculator.Input read(LocalDate from, LocalDate to) {
        List<MrpCalculator.Demand> demands = new ArrayList<>(demands("""
                select item_id, due_date as on_date, sum(quantity) as quantity from mfg.plan_line
                where due_date between :from and :to group by item_id, due_date
                """, MrpCalculator.DemandSource.PLAN, from, to));
        demands.addAll(demands("""
                select m.item_id, o.start_date as on_date,
                    sum(m.required_quantity - m.issued_quantity + m.returned_quantity) as quantity
                from mfg.production_order_material m join mfg.production_order o on o.id = m.production_order_id
                where o.closed_on is null and m.kind = 'MATERIAL' and o.start_date <= :to
                    and m.required_quantity > m.issued_quantity - m.returned_quantity
                group by m.item_id, o.start_date
                """, MrpCalculator.DemandSource.ORDER, from, to));
        List<MrpCalculator.Supply> supplies = new ArrayList<>(jdbc.sql("""
                        select item_id, due_date, sum(quantity - received_quantity - rejected_quantity) as quantity
                        from mfg.production_order
                        where closed_on is null and quantity > received_quantity + rejected_quantity
                        group by item_id, due_date
                        """)
                .query((rs, row) -> new MrpCalculator.Supply(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("due_date", LocalDate.class),
                        rs.getBigDecimal("quantity")))
                .list());
        purchasing
                .incomingSupply(from)
                .forEach(line ->
                        supplies.add(new MrpCalculator.Supply(line.itemId(), line.expectedDate(), line.quantity())));
        return new MrpCalculator.Input(from, to, inventory.standardStock(), demands, supplies, plannings(), boms());
    }

    private List<MrpCalculator.Demand> demands(
            String sql, MrpCalculator.DemandSource source, LocalDate from, LocalDate to) {
        return jdbc.sql(sql)
                .param("from", from)
                .param("to", to)
                .query((rs, row) -> new MrpCalculator.Demand(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("on_date", LocalDate.class),
                        rs.getBigDecimal("quantity"),
                        source))
                .list();
    }

    private Map<UUID, MrpCalculator.Planning> plannings() {
        Map<UUID, MrpCalculator.Planning> plannings = new HashMap<>();
        jdbc.sql("select item_id, procurement, lead_time_days, safety_stock, lot_multiple from mfg.item_planning")
                .query(rs -> {
                    plannings.put(
                            rs.getObject("item_id", UUID.class),
                            new MrpCalculator.Planning(
                                    ProcurementType.valueOf(rs.getString("procurement")),
                                    rs.getInt("lead_time_days"),
                                    rs.getBigDecimal("safety_stock"),
                                    rs.getBigDecimal("lot_multiple")));
                });
        return plannings;
    }

    private Map<UUID, List<MrpCalculator.BomVersion>> boms() {
        Map<UUID, List<MrpCalculator.Material>> materials = new HashMap<>();
        jdbc.sql("""
                        select l.bom_id, l.item_id, l.base_quantity, l.scrap_percent
                        from mfg.bom_line l join mfg.bom b on b.id = l.bom_id
                        where b.status = 'ACTIVE' and l.kind = 'MATERIAL' order by l.bom_id, l.line_no
                        """)
                .query((rs, row) -> new MaterialRow(
                        rs.getObject("bom_id", UUID.class),
                        new MrpCalculator.Material(
                                rs.getObject("item_id", UUID.class),
                                rs.getBigDecimal("base_quantity"),
                                rs.getBigDecimal("scrap_percent"))))
                .list()
                .forEach(row -> materials
                        .computeIfAbsent(row.bomId(), key -> new ArrayList<>())
                        .add(row.material()));
        Map<UUID, List<MrpCalculator.BomVersion>> versions = new LinkedHashMap<>();
        jdbc.sql("select id, item_id, effective_from, output_quantity from mfg.bom where status = 'ACTIVE' order by id")
                .query((rs, row) -> new VersionRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("effective_from", LocalDate.class),
                        rs.getBigDecimal("output_quantity")))
                .list()
                .forEach(row -> versions.computeIfAbsent(row.itemId(), key -> new ArrayList<>())
                        .add(new MrpCalculator.BomVersion(
                                row.effectiveFrom(),
                                row.outputQuantity(),
                                materials.getOrDefault(row.id(), List.of()))));
        return versions;
    }
}
