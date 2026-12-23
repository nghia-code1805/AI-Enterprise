package vn.mep.inventory.internal.count;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.StockCountAdjusted;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng kiểm kê, ánh xạ {@code inv.stock_count_line}: một chỗ để hàng, số hệ thống và số đếm theo đơn vị cơ sở. */
@Entity
@Table(schema = "inv", name = "stock_count_line")
@AuditTrail
public class StockCountLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng; {@code counted} trống là chưa đếm. */
    record Content(
            UUID itemId,
            @Nullable UUID locationId,
            @Nullable UUID lotId,
            BigDecimal system,
            @Nullable BigDecimal counted,
            @Nullable BigDecimal unitCost,
            @Nullable String note) {

        Content {
            Objects.requireNonNull(itemId, "itemId");
            system = Amounts.quantity(system);
            counted = counted == null ? null : Amounts.quantity(counted);
            unitCost = unitCost == null ? null : Amounts.unitPrice(unitCost);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stock_count_id", nullable = false, updatable = false)
    private StockCount stockCount;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "location_id")
    private @Nullable UUID locationId;

    @Column(name = "lot_id")
    private @Nullable UUID lotId;

    @Column(name = "system_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal systemQuantity;

    @Column(name = "counted_quantity", precision = 19, scale = 4)
    private @Nullable BigDecimal countedQuantity;

    @Column(name = "unit_cost", precision = 19, scale = 4)
    private @Nullable BigDecimal unitCost;

    @Column(name = "amount", precision = 19, scale = 0)
    private @Nullable BigDecimal amount;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    protected StockCountLine() {
        this.itemId = new UUID(0, 0);
        this.systemQuantity = BigDecimal.ZERO;
    }

    StockCountLine(StockCount stockCount, int lineNo, Content content) {
        this();
        this.stockCount = Objects.requireNonNull(stockCount, "stockCount");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return StockCountAdjusted.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return stockCount.requireId();
    }

    void change(Content content) {
        this.itemId = content.itemId();
        this.locationId = content.locationId();
        this.lotId = content.lotId();
        this.systemQuantity = content.system();
        this.countedQuantity = content.counted();
        this.unitCost = content.unitCost();
        this.note = content.note();
    }

    /** Giá trị chênh lệch do kho tính lúc ghi sổ. */
    void valuate(BigDecimal value) {
        this.amount = Amounts.vnd(value);
    }

    /** Số đếm trừ số hệ thống: âm là thiếu, dương là thừa. Gọi khi đã đếm. */
    public BigDecimal difference() {
        return Objects.requireNonNull(countedQuantity, "countedQuantity").subtract(systemQuantity);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getItemId() {
        return itemId;
    }

    public @Nullable UUID getLocationId() {
        return locationId;
    }

    public @Nullable UUID getLotId() {
        return lotId;
    }

    public BigDecimal getSystemQuantity() {
        return systemQuantity;
    }

    public @Nullable BigDecimal getCountedQuantity() {
        return countedQuantity;
    }

    public @Nullable BigDecimal getUnitCost() {
        return unitCost;
    }

    public @Nullable BigDecimal getAmount() {
        return amount;
    }

    public @Nullable String getNote() {
        return note;
    }

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("itemId", itemId);
        content.put("locationId", locationId);
        content.put("lotId", lotId);
        content.put("systemQuantity", systemQuantity);
        content.put("countedQuantity", countedQuantity);
        content.put("unitCost", unitCost);
        content.put("amount", amount);
        content.put("note", note);
        return content;
    }
}
