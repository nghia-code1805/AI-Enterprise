package vn.mep.accounting.internal.costing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Bảng giá thành của một lệnh, ánh xạ {@code acc.cost_sheet}; số do {@link Costing} tính. */
@Entity
@Table(schema = "acc", name = "cost_sheet")
class CostSheet extends CostingRunLine<Costing.Sheet> {

    @Column(name = "production_order_id", nullable = false)
    private UUID orderId;

    @Column(name = "workshop_id", nullable = false)
    private UUID workshopId;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "cost_level", nullable = false)
    private int level;

    @Column(name = "closed", nullable = false)
    private boolean closed;

    @Column(name = "opening_material", nullable = false, precision = 19, scale = 0)
    private BigDecimal openingMaterial;

    @Column(name = "opening_labor", nullable = false, precision = 19, scale = 0)
    private BigDecimal openingLabor;

    @Column(name = "opening_overhead", nullable = false, precision = 19, scale = 0)
    private BigDecimal openingOverhead;

    @Column(name = "material_cost", nullable = false, precision = 19, scale = 0)
    private BigDecimal materialCost;

    @Column(name = "variance_in", nullable = false, precision = 19, scale = 0)
    private BigDecimal varianceIn;

    @Column(name = "labor_cost", nullable = false, precision = 19, scale = 0)
    private BigDecimal laborCost;

    @Column(name = "overhead_cost", nullable = false, precision = 19, scale = 0)
    private BigDecimal overheadCost;

    @Column(name = "excluded_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal excluded;

    @Column(name = "scrap_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal scrap;

    @Column(name = "closing_material", nullable = false, precision = 19, scale = 0)
    private BigDecimal closingMaterial;

    @Column(name = "closing_labor", nullable = false, precision = 19, scale = 0)
    private BigDecimal closingLabor;

    @Column(name = "closing_overhead", nullable = false, precision = 19, scale = 0)
    private BigDecimal closingOverhead;

    @Column(name = "received_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal received;

    @Column(name = "wip_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal wipQuantity;

    @Column(name = "equivalent_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal equivalentQuantity;

    @Column(name = "total_cost", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalCost;

    @Column(name = "unit_cost", precision = 19, scale = 4)
    private @Nullable BigDecimal unitCost;

    @Column(name = "provisional_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal provisional;

    @Column(name = "variance_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal variance;

    /** Dành cho JPA. */
    protected CostSheet() {
        this.orderId = new UUID(0, 0);
        this.workshopId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.openingMaterial = BigDecimal.ZERO;
        this.openingLabor = BigDecimal.ZERO;
        this.openingOverhead = BigDecimal.ZERO;
        this.materialCost = BigDecimal.ZERO;
        this.varianceIn = BigDecimal.ZERO;
        this.laborCost = BigDecimal.ZERO;
        this.overheadCost = BigDecimal.ZERO;
        this.excluded = BigDecimal.ZERO;
        this.scrap = BigDecimal.ZERO;
        this.closingMaterial = BigDecimal.ZERO;
        this.closingLabor = BigDecimal.ZERO;
        this.closingOverhead = BigDecimal.ZERO;
        this.received = BigDecimal.ZERO;
        this.wipQuantity = BigDecimal.ZERO;
        this.equivalentQuantity = BigDecimal.ZERO;
        this.totalCost = BigDecimal.ZERO;
        this.provisional = BigDecimal.ZERO;
        this.variance = BigDecimal.ZERO;
    }

    CostSheet(CostingRun run, int lineNo, Costing.Sheet content) {
        super(run, lineNo);
        this.orderId = content.orderId();
        this.workshopId = content.workshopId();
        this.itemId = content.itemId();
        this.openingMaterial = content.openingMaterial();
        this.openingLabor = content.openingLabor();
        this.openingOverhead = content.openingOverhead();
        this.materialCost = content.materialCost();
        this.varianceIn = content.varianceIn();
        this.laborCost = content.laborCost();
        this.overheadCost = content.overheadCost();
        this.excluded = content.excluded();
        this.scrap = content.scrap();
        this.closingMaterial = content.closingMaterial();
        this.closingLabor = content.closingLabor();
        this.closingOverhead = content.closingOverhead();
        this.received = content.received();
        this.wipQuantity = content.wipQuantity();
        this.equivalentQuantity = content.equivalentQuantity();
        this.totalCost = content.totalCost();
        this.provisional = content.provisional();
        this.variance = content.variance();
        change(content);
    }

    @Override
    final void change(Costing.Sheet content) {
        this.orderId = content.orderId();
        this.workshopId = content.workshopId();
        this.itemId = content.itemId();
        this.level = content.level();
        this.closed = content.closed();
        this.openingMaterial = content.openingMaterial();
        this.openingLabor = content.openingLabor();
        this.openingOverhead = content.openingOverhead();
        this.materialCost = content.materialCost();
        this.varianceIn = content.varianceIn();
        this.laborCost = content.laborCost();
        this.overheadCost = content.overheadCost();
        this.excluded = content.excluded();
        this.scrap = content.scrap();
        this.closingMaterial = content.closingMaterial();
        this.closingLabor = content.closingLabor();
        this.closingOverhead = content.closingOverhead();
        this.received = content.received();
        this.wipQuantity = content.wipQuantity();
        this.equivalentQuantity = content.equivalentQuantity();
        this.totalCost = content.totalCost();
        this.unitCost = content.unitCost();
        this.provisional = content.provisional();
        this.variance = content.variance();
    }

    @Override
    Costing.Sheet content() {
        return new Costing.Sheet(
                orderId,
                workshopId,
                itemId,
                level,
                closed,
                openingMaterial,
                openingLabor,
                openingOverhead,
                materialCost,
                varianceIn,
                laborCost,
                overheadCost,
                excluded,
                scrap,
                closingMaterial,
                closingLabor,
                closingOverhead,
                received,
                wipQuantity,
                equivalentQuantity,
                totalCost,
                unitCost,
                provisional,
                variance);
    }
}
