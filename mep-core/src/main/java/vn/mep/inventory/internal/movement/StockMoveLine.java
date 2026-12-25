package vn.mep.inventory.internal.movement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.internal.stock.LotIssue;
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
     * @param rejectedQuantity     số không đạt kiểm tra đầu vào theo đơn vị của dòng (chỉ dòng nhập mua): không vào kho
     * @param rejectedBaseQuantity số không đạt theo đơn vị cơ sở
     * @param inspectionNote       ghi chú kiểm tra đầu vào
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
            @Nullable UUID originalLineId,
            @Nullable BigDecimal rejectedQuantity,
            @Nullable BigDecimal rejectedBaseQuantity,
            @Nullable String inspectionNote,
            @Nullable OverheadUse overhead) {

        Content {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            quantity = Amounts.quantity(Objects.requireNonNull(quantity, "quantity"));
            baseQuantity = Amounts.quantity(Objects.requireNonNull(baseQuantity, "baseQuantity"));
            unitCost = unitCost == null ? null : Amounts.unitPrice(unitCost);
            amount = amount == null ? null : Amounts.vnd(amount);
            rejectedQuantity = rejectedQuantity == null ? null : Amounts.quantity(rejectedQuantity);
            rejectedBaseQuantity = rejectedBaseQuantity == null ? null : Amounts.quantity(rejectedBaseQuantity);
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

    @Column(name = "rejected_quantity", precision = 19, scale = 4)
    private @Nullable BigDecimal rejectedQuantity;

    @Column(name = "rejected_base_quantity", precision = 19, scale = 4)
    private @Nullable BigDecimal rejectedBaseQuantity;

    @Column(name = "inspection_note")
    private @Nullable String inspectionNote;

    @Column(name = "expense_account", length = 20)
    private @Nullable String expenseAccount;

    @Column(name = "expense_org_unit_id")
    private @Nullable UUID expenseOrgUnitId;

    @Column(name = "allocation_months")
    private @Nullable Integer allocationMonths;

    @Column(name = "allocation_start")
    private @Nullable LocalDate allocationStart;

    @Column(name = "allocation_expense_account", length = 20)
    private @Nullable String allocationExpenseAccount;

    @Enumerated(EnumType.STRING)
    @Column(name = "lot_issue")
    private @Nullable LotIssue lotIssue;

    @Column(name = "skipped_lot_id")
    private @Nullable UUID skippedLotId;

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
        this.rejectedQuantity = content.rejectedQuantity();
        this.rejectedBaseQuantity = content.rejectedBaseQuantity();
        this.inspectionNote = content.inspectionNote();
        OverheadUse overhead = content.overhead();
        this.expenseAccount = overhead == null ? null : overhead.expenseAccount();
        this.expenseOrgUnitId = overhead == null ? null : overhead.orgUnitId();
        this.allocationMonths = overhead == null ? null : overhead.allocationMonths();
        this.allocationStart = overhead == null ? null : overhead.allocationStart();
        this.allocationExpenseAccount = overhead == null ? null : overhead.allocationExpenseAccount();
    }

    /** Nội dung dòng của phiếu đảo: cùng số lượng, vị trí, lô, giá trị; trỏ về dòng này. Số không đạt không chép (không vào kho). */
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
                requireId(),
                null,
                null,
                null,
                getOverhead());
    }

    /**
     * Gắn giá trị tính lúc ghi sổ (dòng xuất, dòng chuyển; dòng nhập mà chứng từ nguồn tính lại giá); đơn giá suy ra theo đơn vị của dòng. Gọi khi phiếu đã duyệt đủ
     * cấp, trước {@code markPosted} (trigger của bảng dòng chặn sửa dòng khi phiếu đã {@code POSTED}).
     */
    void valuate(BigDecimal value) {
        this.amount = Amounts.vnd(value);
        this.unitCost = Amounts.divide(this.amount, quantity, Amounts.UNIT_PRICE_SCALE);
    }

    /**
     * Ghi nhận dòng xuất đã lấy lô khác lô phải lấy trước (thiết kế GĐ 5 lát 5 mục 4.4); gọi lúc ghi sổ, như {@link #valuate}. Không vào mã
     * băm: đây là nhận xét của hệ thống về phiếu, không phải nội dung người lập ký.
     *
     * @param skipped lô bị bỏ qua, chỉ khi {@code issue} là {@code SKIPPED_EARLIER}
     */
    void recordLotIssue(LotIssue issue, @Nullable UUID skipped) {
        this.lotIssue = issue;
        this.skippedLotId = skipped;
    }

    public @Nullable LotIssue getLotIssue() {
        return lotIssue;
    }

    public @Nullable UUID getSkippedLotId() {
        return skippedLotId;
    }

    /** Nơi chịu chi phí; chỉ dòng xuất dùng chung. */
    public @Nullable OverheadUse getOverhead() {
        return expenseAccount == null || expenseOrgUnitId == null
                ? null
                : new OverheadUse(
                        expenseAccount, expenseOrgUnitId, allocationMonths, allocationStart, allocationExpenseAccount);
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

    public @Nullable BigDecimal getRejectedQuantity() {
        return rejectedQuantity;
    }

    public @Nullable BigDecimal getRejectedBaseQuantity() {
        return rejectedBaseQuantity;
    }

    public @Nullable String getInspectionNote() {
        return inspectionNote;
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
        if (rejectedQuantity != null) {
            // Chỉ thêm khi có, để mã băm của phiếu ghi sổ trước lát 2 không đổi (ADR 0044).
            content.put("rejectedQuantity", rejectedQuantity);
            content.put("rejectedBaseQuantity", rejectedBaseQuantity);
            content.put("inspectionNote", inspectionNote);
        }
        if (expenseAccount != null) {
            content.put("expenseAccount", expenseAccount);
            content.put("expenseOrgUnitId", expenseOrgUnitId);
            content.put("allocationMonths", allocationMonths);
            content.put("allocationStart", allocationStart);
            content.put("allocationExpenseAccount", allocationExpenseAccount);
        }
        return content;
    }
}
