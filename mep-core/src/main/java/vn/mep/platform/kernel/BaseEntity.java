package vn.mep.platform.kernel;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.Hibernate;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.LazyInitializer;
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
 *       do Hibernate cấp khi lưu ({@link UuidV7Generated}; thực thể đã mang sẵn id thì giữ id đó); chưa lưu thì {@code null}, dùng {@link #requireId()} ở chỗ bắt buộc đã lưu;</li>
 *   <li>{@code version}: khóa lạc quan ({@code @Version}); hai người cùng sửa một bản thì bản lưu sau thất bại với
 *       {@code ObjectOptimisticLockingFailureException}. Kiểu bọc {@link Long} để Spring Data nhận ra thực thể mới
 *       ({@code null} trước khi lưu);</li>
 *   <li>{@code createdAt/createdBy/updatedAt/updatedBy}: do Spring Data auditing điền. Giờ lấy từ bean {@code Clock}
 *       và người dùng lấy từ {@link TenantContext} (xem {@code PersistenceConfiguration}), nên test cố định được cả hai.
 *       Đây là nhật ký tạo/sửa gần nhất, không thay thế nhật ký thay đổi chi tiết (cũ/mới) của mục 9.</li>
 * </ul>
 * <p>
 * Hai thực thể bằng nhau khi cùng lớp (kể cả khi một bên là proxy) và cùng {@code id} khác {@code null}; thực thể
 * chưa lưu chỉ bằng chính nó. {@link #hashCode()} cố định theo lớp để không đổi khi {@code id} được cấp lúc lưu
 * (thực thể nằm trong {@code HashSet} trước khi lưu vẫn tìm thấy được sau đó).
 * <p>
 * {@link #equals(Object)} không khởi tạo proxy của bên kia: proxy chưa nạp được so theo lớp thực thể mà nó được tạo
 * cho ({@code getPersistentClass}), {@code id} đọc qua getter (không nạp), nên {@code entity.equals(proxy)} dùng được
 * cả với proxy tách rời chưa nạp. Với thực thể có kế thừa, proxy chưa nạp của lớp cha không bằng thực thể lớp con dù
 * cùng {@code id}: so sánh cùng kiểu khai báo. Chiều ngược lại, {@code proxy.equals(...)} trên proxy tách rời chưa nạp,
 * Hibernate nạp thực thể trước khi mã ở đây chạy nên vẫn ném {@code LazyInitializationException}: so sánh theo
 * {@code id} hoặc viết {@code entity.equals(proxy)}. Cùng hạn chế với {@link #hashCode()}: gọi {@code hashCode()} trên
 * proxy tách rời chưa nạp cũng làm Hibernate nạp proxy trước khi mã ở đây chạy, nên không đưa proxy chưa nạp vào
 * {@code HashSet} hay khóa của {@code HashMap}; dùng {@code id} làm khóa.
 */
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class BaseEntity {

    @Id
    @UuidV7Generated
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

    /**
     * Đặt id từ bên ngoài, chỉ dùng ở hàm dựng của thực thể mà id đến từ nơi khác (như {@code plt.app_user}: id là claim
     * {@code sub} của Keycloak). {@link UuidV7Generator} giữ id này thay vì cấp id mới. Thực thể khác để Hibernate cấp.
     *
     * @throws IllegalStateException khi thực thể đã có id
     */
    protected final void assignId(UUID assigned) {
        if (this.id != null) {
            throw new IllegalStateException("Thực thể " + getClass().getSimpleName() + " đã có id " + this.id);
        }
        this.id = Objects.requireNonNull(assigned, "assigned");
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
        if (other == null || classWithoutInitializing(this) != classWithoutInitializing(other)) {
            return false;
        }
        UUID thisId = getId();
        // Đọc qua getter: nếu other là proxy chưa nạp thì truy cập field trực tiếp sẽ ra null; getter id không nạp
        // proxy.
        return thisId != null && thisId.equals(((BaseEntity) other).getId());
    }

    @Override
    public int hashCode() {
        return classWithoutInitializing(this).hashCode();
    }

    /**
     * Lớp của {@code entity} mà không khởi tạo proxy ({@code Hibernate.getClass} nạp proxy nên ném
     * {@code LazyInitializationException} khi proxy đã tách rời; {@code Hibernate.getClassLazy} cũng cần session để
     * tìm lớp con thật). Proxy chưa nạp trả lớp thực thể nó được tạo cho; proxy đã nạp trả lớp thật của đối tượng bên
     * trong; đối tượng thường trả lớp của chính nó.
     */
    private static Class<?> classWithoutInitializing(Object entity) {
        if (entity instanceof HibernateProxy proxy) {
            LazyInitializer initializer = proxy.getHibernateLazyInitializer();
            return initializer.isUninitialized()
                    ? initializer.getPersistentClass()
                    : initializer.getImplementation().getClass();
        }
        return entity.getClass();
    }
}
