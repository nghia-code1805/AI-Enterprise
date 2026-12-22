package vn.mep.purchasing.internal.requisition;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng đề nghị mua, ánh xạ {@code pur.requisition_line}. Chỉ đổi qua {@link Requisition#replaceLines}. */
@Entity
@Table(schema = "pur", name = "requisition_line")
@AuditTrail
public class RequisitionLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng. */
    record Content(
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            @Nullable LocalDate needDate,
            @Nullable String note) {

        Content {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            quantity = Amounts.quantity(Objects.requireNonNull(quantity, "quantity"));
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requisition_id", nullable = false, updatable = false)
    private Requisition requisition;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false)
    private UUID uomId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "need_date")
    private @Nullable LocalDate needDate;

    @Column(name = "note")
    private @Nullable String note;

    protected RequisitionLine() {
        this.itemId = new UUID(0, 0);
        this.uomId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
    }

    RequisitionLine(Requisition requisition, int lineNo, Content content) {
        this.requisition = Objects.requireNonNull(requisition, "requisition");
        this.lineNo = lineNo;
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = content.quantity();
        this.needDate = content.needDate();
        this.note = content.note();
    }

    @Override
    public String documentType() {
        return Requisition.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return requisition.requireId();
    }

    void change(Content content) {
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = content.quantity();
        this.needDate = content.needDate();
        this.note = content.note();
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

    public @Nullable LocalDate getNeedDate() {
        return needDate;
    }

    public @Nullable String getNote() {
        return note;
    }

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("itemId", itemId);
        content.put("uomId", uomId);
        content.put("quantity", quantity);
        content.put("needDate", needDate);
        content.put("note", note);
        return content;
    }
}
