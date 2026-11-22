package vn.mep.platform.kernel;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.Hibernate;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * Lớp nền của mọi thực thể JPA trong MEP: khóa chính, khóa lạc quan và nhật ký tạo/sửa.
 * <ul>
 *   <li>{@code id}: UUID phiên bản 7 (sắp theo thời gian nên chỉ mục B-tree không bị phân mảnh như UUID ngẫu nhiên),
 *       do Hibernate cấp khi lưu; chưa lưu thì {@code null}, dùng {@link #requireId()} ở chỗ bắt buộc đã lưu;</li>
 *   <li>{@code version}: khóa lạc quan ({@code @Version}); hai người cùng sửa một bản thì bản lưu sau thất bại với
 *       {@code ObjectOptimisticLockingFailureException}. Kiểu bọc {@link Long} để Spring Data nhận ra thực thể mới
 *       ({@code null} trước khi lưu);</li>
 *   <li>{@code createdAt/createdBy/updatedAt/updatedBy}: do Spring Data auditing điền. Giờ lấy từ bean {@code Clock}
 *       và người dùng lấy từ {@link TenantContext} (xem {@code PersistenceConfiguration}), nên test cố định được cả hai.
 *       Đây là nhật ký tạo/sửa gần nhất, không thay thế nhật ký thay đổi chi tiết (cũ/mới) của mục 9.</li>
 * </ul>
 * <p>
 * Hai thực thể bằng nhau khi cùng lớp thật (kể cả khi một bên là proxy) và cùng {@code id} khác {@code null}; thực
 * thể chưa lưu chỉ bằng chính nó. {@link #hashCode()} cố định theo lớp để không đổi khi {@code id} được cấp lúc lưu
 * (thực thể nằm trong {@code HashSet} trước khi lưu vẫn tìm thấy được sau đó).
 */
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class BaseEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private @Nullable UUID id;

    @Version
    @Column(name = "version", nullable = false)
    private @Nullable Long version;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private @Nullable Instant createdAt;

    @CreatedBy
    @Column(name = "created_by", nullable = false, updatable = false)
    private @Nullable UUID createdBy;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private @Nullable Instant updatedAt;

    @LastModifiedBy
    @Column(name = "updated_by", nullable = false)
    private @Nullable UUID updatedBy;

    /** Id của thực thể; {@code null} khi chưa lưu. */
    public @Nullable UUID getId() {
        return id;
    }

    /**
     * Id của thực thể, dùng ở chỗ bắt buộc thực thể đã được lưu.
     *
     * @throws IllegalStateException khi thực thể chưa lưu nên chưa có id
     */
    public UUID requireId() {
        UUID current = getId();
        if (current == null) {
            throw new IllegalStateException(
                    "Thực thể " + Hibernate.getClass(this).getSimpleName() + " chưa được lưu nên chưa có id.");
        }
        return current;
    }

    /** Số phiên bản (khóa lạc quan), bắt đầu từ 0 khi lưu lần đầu; {@code null} khi chưa lưu. */
    public @Nullable Long getVersion() {
        return version;
    }

    public @Nullable Instant getCreatedAt() {
        return createdAt;
    }

    public @Nullable UUID getCreatedBy() {
        return createdBy;
    }

    public @Nullable Instant getUpdatedAt() {
        return updatedAt;
    }

    public @Nullable UUID getUpdatedBy() {
        return updatedBy;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        if (this == other) {
            return true;
        }
        if (other == null || Hibernate.getClass(this) != Hibernate.getClass(other)) {
            return false;
        }
        UUID thisId = getId();
        // Đọc qua getter: nếu other là proxy chưa nạp thì truy cập field trực tiếp sẽ ra null.
        return thisId != null && thisId.equals(((BaseEntity) other).getId());
    }

    @Override
    public int hashCode() {
        return Hibernate.getClass(this).hashCode();
    }
}
