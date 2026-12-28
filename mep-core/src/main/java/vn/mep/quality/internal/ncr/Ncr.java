package vn.mep.quality.internal.ncr;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.platform.kernel.SeparationLevel;

/**
 * Phiếu xử lý hàng không phù hợp, chứng từ {@code NCR} ánh xạ {@code qms.ncr} (ADR 0055): người lập mô tả lỗi, nguyên nhân và đề xuất cách
 * xử lý; duyệt là quyết định, người quyết định là người duyệt. Dừng ở {@code APPROVED}, không sinh phiếu kho hay bút toán.
 */
@Entity
@Table(schema = "qms", name = "ncr")
@AuditTrail
public class Ncr extends DocumentEntity {

    /** Loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "NCR";

    /** Nội dung phiếu. */
    record Content(
            UUID orgUnitId,
            LocalDate docDate,
            @Nullable UUID inspectionId,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            String defect,
            @Nullable String cause,
            Disposition disposition) {}

    @Column(name = "inspection_id")
    private @Nullable UUID inspectionId;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false)
    private UUID uomId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "defect", nullable = false)
    private String defect;

    @Column(name = "cause")
    private @Nullable String cause;

    @Enumerated(EnumType.STRING)
    @Column(name = "disposition", nullable = false)
    private Disposition disposition;

    /** Dành cho JPA. */
    protected Ncr() {
        this.itemId = new UUID(0L, 0L);
        this.uomId = new UUID(0L, 0L);
        this.quantity = BigDecimal.ONE;
        this.defect = "";
        this.disposition = Disposition.REWORK;
    }

    Ncr(Content content) {
        super(content.orgUnitId(), content.docDate(), RetentionClass.R5);
        this.inspectionId = content.inspectionId();
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = Amounts.quantity(content.quantity());
        this.defect = content.defect();
        this.cause = content.cause();
        this.disposition = content.disposition();
    }

    void change(Content content) {
        requireDraft();
        changeOrgUnit(content.orgUnitId());
        changeDocDate(content.docDate());
        this.inspectionId = content.inspectionId();
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = Amounts.quantity(content.quantity());
        this.defect = content.defect();
        this.cause = content.cause();
        this.disposition = content.disposition();
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "NCR";
    }

    @Override
    public String permissionBase() {
        return "quality.ncr";
    }

    @Override
    public String documentSummary() {
        return defect;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.ITEM, itemId);
    }

    @Override
    public SeparationLevel separationLevel() {
        return SeparationLevel.CREATOR;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("inspectionId", inspectionId);
        content.put("itemId", itemId);
        content.put("uomId", uomId);
        content.put("quantity", quantity);
        content.put("defect", defect);
        content.put("cause", cause);
        content.put("disposition", disposition.name());
        return content;
    }

    public @Nullable UUID getInspectionId() {
        return inspectionId;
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

    public String getDefect() {
        return defect;
    }

    public @Nullable String getCause() {
        return cause;
    }

    public Disposition getDisposition() {
        return disposition;
    }
}
