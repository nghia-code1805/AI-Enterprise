package vn.mep.inventory.internal.movement;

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
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng phiếu kho: mặt hàng, số lượng theo đơn vị của dòng và đơn vị cơ sở, vị trí, lô, giá trị. Dòng nhập mang đơn giá lấy từ
 * chứng từ nguồn (hoặc người lập, với tồn đầu kỳ); dòng xuất và chuyển nhận giá trị lúc ghi sổ theo phương pháp giá.
 */
@Entity
@Table(schema = "inv", name = "stock_move_line")
@AuditTrail
public class StockMoveLine extends TenantEntity implements DocumentLine {

    /**
     * Nội dung một dòng (đã kiểm và quy đổi).
     *
     * @param itemId         mặt hàng
     * @param uomId          đơn vị tính của dòng
     * @param quantity       số lượng theo đơn vị của dòng
     * @param baseQuantity   số lượng theo đơn vị cơ sở
     * @param locationId     vị trí ở kho của phiếu
     * @param toLocationId   vị trí ở kho đến (phiếu chuyển)
     * @param lotId          lô hoặc serial
     * @param unitCost       đơn giá nhập theo đơn vị của dòng (dòng nhập)
     * @param amount         giá trị dòng (VND): dòng nhập lúc lưu, dòng xuất lúc ghi sổ, dòng đảo chép dòng gốc
     * @param sourceLineId   dòng chứng từ nguồn
     * @param originalLineId dòng của phiếu gốc (dòng phiếu đảo)
     */
    record Content(
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            @Nullable UUID locationId,
            @Nullable UUID toLocationId,
            @Nullable UUID lotId,
            @Nullable BigDecimal unitCost,
            @Nullable BigDecimal amount,
            @Nullable UUID sourceLineId,
            @Nullable UUID originalLineId) {

        Content {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            quantity = Amounts.quantity(Objects.requireNonNull(quantity, "quantity"));
            baseQuantity = Amounts.quantity(Objects.requireNonNull(baseQuantity, "baseQuantity"));
            unitCost = unitCost == null ? null : Amounts.unitPrice(unitCost);
            amount = amount == null ? null : Amounts.vnd(amount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stock_move_id", nullable = false, updatable = false)
    private StockMove stockMove;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false)
    private UUID uomId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "base_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal baseQuantity;

    @Column(name = "location_id")
    private @Nullable UUID locationId;

    @Column(name = "to_location_id")
    private @Nullable UUID toLocationId;

    @Column(name = "lot_id")
    private @Nullable UUID lotId;

    @Column(name = "unit_cost", precision = 19, scale = 4)
    private @Nullable BigDecimal unitCost;

    @Column(name = "amount", precision = 19, scale = 0)
    private @Nullable BigDecimal amount;

    @Column(name = "source_line_id")
    private @Nullable UUID sourceLineId;

    @Column(name = "original_line_id", updatable = false)
    private @Nullable UUID originalLineId;

    protected StockMoveLine() {
        this.itemId = new UUID(0, 0);
        this.uomId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
        this.baseQuantity = BigDecimal.ZERO;
    }

    StockMoveLine(StockMove stockMove, int lineNo, Content content) {
        this.stockMove = Objects.requireNonNull(stockMove, "stockMove");
        this.lineNo = lineNo;
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = content.quantity();
        this.baseQuantity = content.baseQuantity();
        this.originalLineId = content.originalLineId();
        apply(content);
    }

    @Override
    public String documentType() {
        return stockMove.documentType();
    }

    @Override
    public UUID documentId() {
        return stockMove.requireId();
    }

    void change(Content content) {
        if (!Objects.equals(originalLineId, content.originalLineId())) {
            throw new IllegalStateException("Dòng phiếu đảo không đổi dòng gốc.");
        }
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = content.quantity();
        this.baseQuantity = content.baseQuantity();
        apply(content);
    }

    private void apply(Content content) {
        this.locationId = content.locationId();
        this.toLocationId = content.toLocationId();
        this.lotId = content.lotId();
        this.unitCost = content.unitCost();
        this.amount = content.amount();
        this.sourceLineId = content.sourceLineId();
    }

    /** Nội dung dòng của phiếu đảo: cùng số lượng, vị trí, lô, giá trị; trỏ về dòng này. */
    Content reversalContent() {
        return new Content(
                itemId,
                uomId,
                quantity,
                baseQuantity,
                locationId,
                toLocationId,
                lotId,
                unitCost,
                amount,
                sourceLineId,
                requireId());
    }

    /**
     * Gắn giá trị kho tính lúc ghi sổ (dòng xuất, dòng chuyển); đơn giá suy ra theo đơn vị của dòng. Gọi khi phiếu đã duyệt đủ
     * cấp, trước {@code markPosted} (trigger của bảng dòng chặn sửa dòng khi phiếu đã {@code POSTED}).
     */
    void valuate(BigDecimal value) {
        this.amount = Amounts.vnd(value);
        this.unitCost = Amounts.divide(this.amount, quantity, Amounts.UNIT_PRICE_SCALE);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getUomId() {
        return uomId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getBaseQuantity() {
        return baseQuantity;
    }

    public @Nullable UUID getLocationId() {
        return locationId;
    }

    public @Nullable UUID getToLocationId() {
        return toLocationId;
    }

    public @Nullable UUID getLotId() {
        return lotId;
    }

    public @Nullable BigDecimal getUnitCost() {
        return unitCost;
    }

    public @Nullable BigDecimal getAmount() {
        return amount;
    }

    public @Nullable UUID getSourceLineId() {
        return sourceLineId;
    }

    public @Nullable UUID getOriginalLineId() {
        return originalLineId;
    }

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("itemId", itemId);
        content.put("uomId", uomId);
        content.put("quantity", quantity);
        content.put("baseQuantity", baseQuantity);
        content.put("locationId", locationId);
        content.put("toLocationId", toLocationId);
        content.put("lotId", lotId);
        content.put("unitCost", unitCost);
        content.put("amount", amount);
        content.put("sourceLineId", sourceLineId);
        content.put("originalLineId", originalLineId);
        return content;
    }
}
