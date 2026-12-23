package vn.mep.manufacturing.internal;

import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.MappedSuperclass;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Phần chung của một phiên bản BOM hoặc quy trình công đoạn: mặt hàng làm ra, số phiên bản, ngày hiệu lực, trạng thái. Bản hiệu lực ở một
 * ngày là bản {@code ACTIVE} có ngày hiệu lực lớn nhất không sau ngày đó (thiết kế GĐ 3 mục 4).
 */
@MappedSuperclass
public abstract class DefinitionVersion extends TenantEntity {

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private VersionStatus status;

    /** Dành cho JPA. */
    protected DefinitionVersion() {
        this.itemId = new UUID(0L, 0L);
        this.effectiveFrom = LocalDate.EPOCH;
        this.status = VersionStatus.DRAFT;
    }

    protected DefinitionVersion(UUID itemId, int versionNo, LocalDate effectiveFrom) {
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        this.versionNo = versionNo;
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.status = VersionStatus.DRAFT;
    }

    public UUID getItemId() {
        return itemId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public VersionStatus getStatus() {
        return status;
    }

    protected void changeEffectiveFrom(LocalDate newEffectiveFrom) {
        this.effectiveFrom = Objects.requireNonNull(newEffectiveFrom, "newEffectiveFrom");
    }

    /** Nội dung chỉ sửa, xóa và đưa vào dùng khi còn nháp. */
    public void requireDraft() {
        if (status != VersionStatus.DRAFT) {
            throw new BusinessException(
                    ManufacturingErrorCode.VERSION_INVALID_STATE,
                    "Phiên bản " + versionNo + " đã đưa vào dùng, nội dung đã khóa. Chép thành phiên bản mới để đổi.");
        }
    }

    public void activate() {
        requireDraft();
        this.status = VersionStatus.ACTIVE;
    }

    public void deactivate() {
        if (status != VersionStatus.ACTIVE) {
            throw new BusinessException(
                    ManufacturingErrorCode.VERSION_INVALID_STATE,
                    "Phiên bản " + versionNo + " không ở trạng thái đang dùng.");
        }
        this.status = VersionStatus.INACTIVE;
    }
}
