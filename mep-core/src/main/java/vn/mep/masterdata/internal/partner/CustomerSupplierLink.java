package vn.mep.masterdata.internal.partner;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Liên kết bù trừ {@code md.customer_supplier_link} (mục 3, ADR 0008, ADR 0028 mục "Cập nhật 2026-12-15"): một khách hàng và
 * một nhà cung cấp là cùng một công ty, để kế toán bù trừ 131/331 (ACC-NET). Đề nghị ở {@link LinkStatus#PENDING}, người khác
 * người đề nghị duyệt thì {@link LinkStatus#ACTIVE}. Khách hàng, nhà cung cấp, mã số thuế và ngày hiệu lực không đổi sau khi
 * đề nghị: muốn khác thì hủy hoặc ngừng rồi lập liên kết mới.
 */
@Entity
@Table(schema = "md", name = "customer_supplier_link")
@AuditTrail
public class CustomerSupplierLink extends TenantEntity {

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "supplier_id", nullable = false, updatable = false)
    private UUID supplierId;

    @Column(name = "tax_code", nullable = false, updatable = false, length = 10)
    private String taxCode;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private LinkStatus status;

    @Column(name = "approved_by")
    private @Nullable UUID approvedBy;

    @Column(name = "approved_at")
    private @Nullable Instant approvedAt;

    /** Dành cho JPA. */
    protected CustomerSupplierLink() {
        this.customerId = new UUID(0, 0);
        this.supplierId = new UUID(0, 0);
        this.taxCode = "";
        this.effectiveFrom = LocalDate.EPOCH;
        this.status = LinkStatus.PENDING;
    }

    public CustomerSupplierLink(
            UUID customerId, UUID supplierId, String taxCode, LocalDate effectiveFrom, @Nullable String note) {
        this.customerId = Objects.requireNonNull(customerId, "customerId");
        this.supplierId = Objects.requireNonNull(supplierId, "supplierId");
        this.taxCode = Objects.requireNonNull(taxCode, "taxCode");
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.note = note;
        this.status = LinkStatus.PENDING;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public String getTaxCode() {
        return taxCode;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public @Nullable String getNote() {
        return note;
    }

    public LinkStatus getStatus() {
        return status;
    }

    public @Nullable UUID getApprovedBy() {
        return approvedBy;
    }

    public @Nullable Instant getApprovedAt() {
        return approvedAt;
    }

    /**
     * Duyệt đề nghị {@code PENDING}. Liên kết không sửa được sau khi đề nghị nên người sửa cuối luôn là người đề nghị hoặc người
     * vừa đổi trạng thái; vẫn so cả {@code updatedBy} cho chắc như khách hàng, nhà cung cấp.
     */
    public void approve(UUID approver, Instant at) {
        Objects.requireNonNull(approver, "approver");
        requireStatus(LinkStatus.PENDING, "Chỉ duyệt được liên kết đang chờ duyệt");
        if (approver.equals(getCreatedBy()) || approver.equals(getUpdatedBy())) {
            throw new BusinessException(
                    MasterDataErrorCode.SELF_APPROVAL, "Người đề nghị liên kết bù trừ không được tự duyệt");
        }
        this.status = LinkStatus.ACTIVE;
        this.approvedBy = approver;
        this.approvedAt = Objects.requireNonNull(at, "at");
    }

    /** Hủy đề nghị chưa duyệt. */
    public void cancel() {
        requireStatus(LinkStatus.PENDING, "Chỉ hủy được liên kết đang chờ duyệt");
        this.status = LinkStatus.CANCELLED;
    }

    /** Ngừng liên kết đang hiệu lực: từ đây không lập được chứng từ bù trừ mới cho cặp này. */
    public void deactivate() {
        requireStatus(LinkStatus.ACTIVE, "Chỉ ngừng được liên kết đang hiệu lực");
        this.status = LinkStatus.INACTIVE;
    }

    private void requireStatus(LinkStatus expected, String message) {
        if (status != expected) {
            throw new BusinessException(MasterDataErrorCode.INVALID_STATE, message + " (đang là " + status + ")");
        }
    }
}
