package vn.mep.platform.internal.persistence;

import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.orm.jpa.JpaDialect;
import org.springframework.orm.jpa.JpaTransactionManager;
import vn.mep.platform.kernel.TenantContext;

/**
 * Transaction manager của lõi: {@link JpaTransactionManager} dùng {@link TenantSessionJpaDialect} để mọi
 * transaction đặt {@code app.tenant_id}, {@code lock_timeout} và {@code statement_timeout} khi bắt đầu.
 * <p>
 * Bean này thay bean mặc định của Spring Boot (cùng tên {@code transactionManager}, Boot tự lùi lại); các
 * {@link TransactionManagerCustomizers} của Boot vẫn được áp dụng.
 * <p>
 * Mọi truy cập database phải nằm trong transaction: ngoài transaction không có tenant nên đọc, sửa và xóa thấy 0
 * dòng (không báo lỗi), còn {@code insert} bị RLS từ chối với SQLState {@code 42501}.
 * Đổi tenant giữa chừng một transaction không có tác dụng (xem {@link TenantSessionJpaDialect}).
 * <p>
 * Cũng bật JPA auditing cho {@code BaseEntity}: người tạo/sửa lấy từ {@link TenantContext} và giờ tạo/sửa lấy từ bean
 * {@link Clock} (không dùng giờ hệ thống trực tiếp), nên test đặt được cả hai.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DbSessionProperties.class)
@EnableJpaAuditing(auditorAwareRef = "mepAuditorAware", dateTimeProviderRef = "mepDateTimeProvider")
class PersistenceConfiguration {

    /**
     * Người dùng của phiên hiện tại làm người tạo/sửa. Ngoài mọi phạm vi {@link TenantContext} thì rỗng: cột
     * {@code created_by} là {@code not null} nên lưu sẽ thất bại (và {@code TenantEntity} đã chặn trước đó).
     */
    @Bean
    AuditorAware<UUID> mepAuditorAware() {
        return TenantContext::currentUserId;
    }

    /** Giờ tạo/sửa theo {@link Clock} của lõi; kiểu {@code Instant} khớp cột {@code timestamptz}. */
    @Bean
    DateTimeProvider mepDateTimeProvider(Clock clock) {
        return () -> Optional.of(clock.instant());
    }

    @Bean
    JpaTransactionManager transactionManager(
            EntityManagerFactory entityManagerFactory,
            DbSessionProperties properties,
            ObjectProvider<TransactionManagerCustomizers> customizers) {
        TenantAwareJpaTransactionManager transactionManager =
                new TenantAwareJpaTransactionManager(new TenantSessionJpaDialect(properties));
        transactionManager.setEntityManagerFactory(entityManagerFactory);
        customizers.ifAvailable(customizer -> customizer.customize(transactionManager));
        return transactionManager;
    }

    /**
     * {@link JpaTransactionManager#afterPropertiesSet()} thay dialect bằng dialect của EntityManagerFactory, và nó
     * chạy mỗi khi Spring khởi tạo bean (sau mọi setter), nên {@code setJpaDialect} gọi lúc dựng bị ghi đè mà không
     * báo lỗi: transaction chạy bình thường nhưng không đặt {@code app.tenant_id}. Vì vậy dialect được đặt lại
     * ngay sau {@code afterPropertiesSet}. Dùng constructor không tham số để {@code afterPropertiesSet} không bị
     * gọi từ constructor khi dialect chưa gán.
     */
    private static final class TenantAwareJpaTransactionManager extends JpaTransactionManager {

        private final transient JpaDialect tenantDialect;

        TenantAwareJpaTransactionManager(JpaDialect tenantDialect) {
            this.tenantDialect = tenantDialect;
        }

        @Override
        public void afterPropertiesSet() {
            super.afterPropertiesSet();
            setJpaDialect(tenantDialect);
        }
    }
}
