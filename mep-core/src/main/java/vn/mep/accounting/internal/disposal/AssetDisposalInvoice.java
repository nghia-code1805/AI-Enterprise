package vn.mep.accounting.internal.disposal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Hóa đơn gắn vào chứng từ ghi giảm, ánh xạ {@code acc.asset_disposal_invoice} (ADR 0070). Gắn sau khi chứng từ đã ghi sổ nên không phải nội dung
 * chứng từ; gỡ là đánh dấu, không xóa.
 */
@Entity
@Table(schema = "acc", name = "asset_disposal_invoice")
@AuditTrail
public class AssetDisposalInvoice extends TenantEntity {

    @Column(name = "asset_disposal_id", nullable = false, updatable = false)
    private UUID assetDisposalId;

    @Enumerated(EnumType.STRING)
    @Column(name = "doc_type", nullable = false, updatable = false, length = 30)
    private DisposalInvoiceType docType;

    @Column(name = "doc_id", nullable = false, updatable = false)
    private UUID docId;

    @Column(name = "doc_no", nullable = false, updatable = false, length = 30)
    private String docNo;

    @Column(name = "removed_at")
    private @Nullable Instant removedAt;

    @Column(name = "removed_by")
    private @Nullable UUID removedBy;

    @Column(name = "remove_reason", length = 500)
    private @Nullable String removeReason;

    /** Dành cho JPA. */
    protected AssetDisposalInvoice() {
        this.assetDisposalId = new UUID(0, 0);
        this.docType = DisposalInvoiceType.SALES_INVOICE;
        this.docId = new UUID(0, 0);
        this.docNo = "";
    }

    AssetDisposalInvoice(UUID assetDisposalId, DisposalInvoiceType docType, UUID docId, String docNo) {
        this.assetDisposalId = assetDisposalId;
        this.docType = docType;
        this.docId = docId;
        this.docNo = docNo;
    }

    void remove(UUID by, Instant at, String reason) {
        this.removedBy = by;
        this.removedAt = at;
        this.removeReason = reason;
    }

    public UUID getAssetDisposalId() {
        return assetDisposalId;
    }

    public DisposalInvoiceType getDocType() {
        return docType;
    }

    public UUID getDocId() {
        return docId;
    }

    public String getDocNo() {
        return docNo;
    }

    public @Nullable Instant getRemovedAt() {
        return removedAt;
    }

    public @Nullable UUID getRemovedBy() {
        return removedBy;
    }

    public @Nullable String getRemoveReason() {
        return removeReason;
    }
}
