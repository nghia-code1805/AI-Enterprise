package vn.mep.platform.kernel;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Lớp nền của mọi thực thể thuộc về một tenant (mọi bảng nghiệp vụ có {@code tenant_id}; ADR 0004).
 * <p>
 * Row-Level Security của PostgreSQL là lớp chặn chính; lớp này là lớp chặn thứ hai ở tầng ứng dụng, để lỗi lộ ra
 * sớm bằng thông báo rõ ràng thay vì lỗi vi phạm policy khó đọc:
 * <ul>
 *   <li>lưu thực thể mới: {@code tenantId} chưa có thì gán {@link TenantContext#requireTenantId()}; không có tenant
 *       trong phiên thì thất bại;</li>
 *   <li>flush (insert hoặc update) thực thể đã có {@code tenantId} khác tenant của phiên lúc flush thì thất bại: bắt
 *       trường hợp tenant của phiên đổi giữa chừng trong cùng một persistence context.</li>
 * </ul>
 * Thực thể detached nạp ở tenant này rồi đem {@code save} dưới tenant kia không đi qua lớp chặn này: {@code save}
 * chạy {@code merge}, phiên tenant kia không thấy dòng (RLS) nên khóa lạc quan ({@code @Version}) ném
 * {@code ObjectOptimisticLockingFailureException}; chặn ở đây là RLS cùng {@code @Version}.
 * <p>
 * {@code tenantId} không bao giờ đổi sau khi lưu ({@code updatable = false}) và không nhận từ request: nó chỉ lấy
 * từ {@link TenantContext}.
 */
@MappedSuperclass
public abstract class TenantEntity extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private @Nullable UUID tenantId;

    /** Tenant sở hữu thực thể; {@code null} khi chưa lưu. */
    public @Nullable UUID getTenantId() {
        return tenantId;
    }

    @PrePersist
    @PreUpdate
    void assignOrVerifyTenant() {
        UUID current = TenantContext.requireTenantId();
        UUID owner = tenantId;
        if (owner == null) {
            tenantId = current;
        } else if (!owner.equals(current)) {
            throw new IllegalStateException("Thực thể " + getClass().getSimpleName() + " thuộc tenant " + owner
                    + " nhưng phiên hiện tại chạy dưới tenant " + current + ": không được lưu chéo tenant.");
        }
    }
}
