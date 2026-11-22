package vn.mep.platform.internal.persistence;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.JpaDialect;
import org.springframework.orm.jpa.JpaTransactionManager;

/**
 * Transaction manager của lõi: {@link JpaTransactionManager} dùng {@link TenantSessionJpaDialect} để mọi
 * transaction đặt {@code app.tenant_id}, {@code lock_timeout} và {@code statement_timeout} khi bắt đầu.
 * <p>
 * Bean này thay bean mặc định của Spring Boot (cùng tên {@code transactionManager}, Boot tự lùi lại); các
 * {@link TransactionManagerCustomizers} của Boot vẫn được áp dụng.
 * <p>
 * Mọi truy cập database phải nằm trong transaction: ngoài transaction không có tenant nên RLS cho thấy 0 dòng.
 * Đổi tenant giữa chừng một transaction không có tác dụng (xem {@link TenantSessionJpaDialect}).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DbSessionProperties.class)
class PersistenceConfiguration {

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
