package vn.mep.platform.internal.document;

import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.jpa.boot.spi.IntegratorProvider;
import org.hibernate.jpa.boot.spi.JpaSettings;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Gắn {@link DocumentEditListener} vào {@code EntityManagerFactory} (ADR 0022), cùng cách với listener của nhật ký thay đổi:
 * cộng thêm vào bộ tích hợp đã có, không ghi đè. Listener chạy với mọi thực thể và bỏ qua ngay thứ không phải chứng từ hay
 * dòng chứng từ.
 */
@Configuration(proxyBeanMethods = false)
class DocumentEventHibernateConfiguration {

    /** Danh sách loại chứng từ cho hàng chờ, trạng thái duyệt và việc so mục lục. */
    @Bean
    DocumentTypeCatalog documentTypeCatalog(EntityManagerFactory entityManagerFactory) {
        return new DocumentTypeCatalog(entityManagerFactory.getMetamodel());
    }

    @Bean
    HibernatePropertiesCustomizer documentEditHibernatePropertiesCustomizer(Clock clock) {
        Integrator integrator = new Integrator() {
            @Override
            public void integrate(
                    Metadata metadata, BootstrapContext bootstrapContext, SessionFactoryImplementor sessionFactory) {
                EventListenerRegistry registry = sessionFactory.getEventListenerRegistry();
                DocumentEditListener listener =
                        new DocumentEditListener(new DocumentEditWriter(), new DocumentIndexWriter(), clock);
                registry.appendListeners(EventType.POST_INSERT, listener);
                registry.appendListeners(EventType.POST_UPDATE, listener);
                registry.appendListeners(EventType.POST_DELETE, listener);
            }
        };
        return properties -> {
            List<Integrator> integrators = new ArrayList<>();
            if (properties.get(JpaSettings.INTEGRATOR_PROVIDER) instanceof IntegratorProvider existing) {
                integrators.addAll(existing.getIntegrators());
            }
            integrators.add(integrator);
            IntegratorProvider provider = () -> List.copyOf(integrators);
            properties.put(JpaSettings.INTEGRATOR_PROVIDER, provider);
        };
    }
}
