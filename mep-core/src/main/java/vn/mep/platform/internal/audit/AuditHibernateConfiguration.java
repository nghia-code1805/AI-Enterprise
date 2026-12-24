package vn.mep.platform.internal.audit;

import java.lang.reflect.Field;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.jpa.boot.spi.IntegratorProvider;
import org.hibernate.jpa.boot.spi.JpaSettings;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Gắn hai listener của Hibernate vào {@code EntityManagerFactory} (ADR 0017): {@link AuditEventListener} (nhật ký thay đổi
 * của thực thể {@link AuditTrail}) và {@link TenantConsistencyListener} (chặn đổi tenant giữa transaction). Đi qua
 * {@link HibernatePropertiesCustomizer} đặt {@link IntegratorProvider}: Spring Boot không có chỗ khai listener, và listener cần
 * bean {@link Clock} và {@link PlatformJson} (nên không dựng bằng tên lớp được).
 * <p>
 * Cả hai listener chạy với <b>mọi</b> thực thể của ứng dụng; vì vậy {@link AuditEventListener} tra tên thực thể trong bảng dựng
 * một lần lúc khởi động (chỉ lớp {@link AuditTrail}) và bỏ qua phần còn lại ngay, còn {@link TenantConsistencyListener} chỉ
 * kiểm {@link TenantEntity}. Gắn {@link AuditTrail} lên lớp không phải {@link TenantEntity}, lên lớp {@code @Table} thiếu
 * {@code schema}, hoặc lên lớp có collection <b>sở hữu</b> ({@code @ElementCollection}, {@code @ManyToMany} phía sở hữu,
 * {@code @OneToMany} với {@code @JoinColumn}) làm lõi từ chối khởi động thay vì lỗi (hay thiếu dấu vết) ở lần ghi đầu tiên.
 * Collection nghịch đảo ({@code mappedBy}) được phép và bị bỏ qua.
 */
@Configuration(proxyBeanMethods = false)
class AuditHibernateConfiguration {

    @Bean
    HibernatePropertiesCustomizer auditHibernatePropertiesCustomizer(Clock clock, PlatformJson json) {
        Integrator auditIntegrator = new AuditIntegrator(clock, json);
        return properties -> {
            // Cộng thêm vào bộ tích hợp đã có (nếu có), không ghi đè.
            List<Integrator> integrators = new ArrayList<>();
            if (properties.get(JpaSettings.INTEGRATOR_PROVIDER) instanceof IntegratorProvider existing) {
                integrators.addAll(existing.getIntegrators());
            }
            integrators.add(auditIntegrator);
            IntegratorProvider provider = () -> List.copyOf(integrators);
            properties.put(JpaSettings.INTEGRATOR_PROVIDER, provider);
        };
    }

    /** Đăng ký listener khi {@code SessionFactory} dựng xong, lúc đã biết danh sách thực thể ({@link Metadata}). */
    static final class AuditIntegrator implements Integrator {

        /** Độ rộng cột {@code plt.audit_log.entity_type}. */
        private static final int MAX_ENTITY_TYPE_LENGTH = 100;

        private final Clock clock;
        private final PlatformJson json;

        AuditIntegrator(Clock clock, PlatformJson json) {
            this.clock = clock;
            this.json = json;
        }

        @Override
        public void integrate(
                Metadata metadata, BootstrapContext bootstrapContext, SessionFactoryImplementor sessionFactory) {
            EventListenerRegistry registry = sessionFactory.getEventListenerRegistry();
            TenantConsistencyListener consistency = new TenantConsistencyListener();
            registry.appendListeners(EventType.PRE_INSERT, consistency);
            registry.appendListeners(EventType.PRE_UPDATE, consistency);
            registry.appendListeners(EventType.PRE_DELETE, consistency);
            registry.appendListeners(EventType.POST_LOAD, consistency);

            AuditEventListener audit = new AuditEventListener(
                    new AuditWriter(), clock, json, auditedEntityTypes(metadata), redactedProperties(metadata));
            registry.appendListeners(EventType.POST_INSERT, audit);
            registry.appendListeners(EventType.POST_UPDATE, audit);
            registry.appendListeners(EventType.POST_DELETE, audit);
        }

        /** Tên thực thể Hibernate → {@code <schema>.<bảng>} của mọi lớp gắn {@link AuditTrail}. */
        static Map<String, String> auditedEntityTypes(Metadata metadata) {
            Map<String, String> types = new HashMap<>();
            for (PersistentClass entity : metadata.getEntityBindings()) {
                Class<?> mapped;
                try {
                    mapped = entity.getMappedClass();
                } catch (MappingException e) {
                    continue; // thực thể không có lớp Java (dạng map): không thể gắn annotation
                }
                if (!mapped.isAnnotationPresent(AuditTrail.class)) {
                    continue;
                }
                if (!TenantEntity.class.isAssignableFrom(mapped)) {
                    throw new IllegalStateException("Lớp " + mapped.getName() + " gắn @AuditTrail nhưng không kế thừa"
                            + " TenantEntity: nhật ký thay đổi cần tenant_id.");
                }
                requireNoOwningCollection(mapped, entity.getPropertyClosure());
                types.put(entity.getEntityName(), entityType(mapped, entity.getRootTable()));
            }
            return types;
        }

        /** Tên thực thể Hibernate → tên các trường gắn {@link AuditRedacted} của lớp và các lớp cha. */
        static Map<String, Set<String>> redactedProperties(Metadata metadata) {
            Map<String, Set<String>> redacted = new HashMap<>();
            for (PersistentClass entity : metadata.getEntityBindings()) {
                Class<?> mapped;
                try {
                    mapped = entity.getMappedClass();
                } catch (MappingException e) {
                    continue; // thực thể không có lớp Java (dạng map): không thể gắn annotation
                }
                Set<String> names = new HashSet<>();
                for (Class<?> type = mapped; type != null && type != Object.class; type = type.getSuperclass()) {
                    for (Field field : type.getDeclaredFields()) {
                        if (field.isAnnotationPresent(AuditRedacted.class)) {
                            names.add(field.getName());
                        }
                    }
                }
                if (!names.isEmpty()) {
                    redacted.put(entity.getEntityName(), Set.copyOf(names));
                }
            }
            return redacted;
        }

        /**
         * Thay đổi của collection sở hữu chỉ làm Hibernate tăng {@code version} của thực thể chứ không phải một lần sửa thuộc
         * tính, nên nhật ký bỏ sót nó mà không báo (thêm hay bớt một quyền của vai trò, một vai trò của người dùng...). Bắt
         * lúc khởi động để nhà phát triển mô hình hóa liên kết thành thực thể riêng.
         */
        private static void requireNoOwningCollection(Class<?> mapped, List<Property> properties) {
            for (Property property : properties) {
                if (property.getValue() instanceof org.hibernate.mapping.Collection collection
                        && !collection.isInverse()) {
                    throw new IllegalStateException("Lớp " + mapped.getName()
                            + " gắn @AuditTrail nhưng có collection sở hữu '"
                            + property.getName() + "' (@ElementCollection, @ManyToMany phía sở hữu hoặc @OneToMany với"
                            + " @JoinColumn): thay đổi của nó chỉ tăng version của thực thể nên nhật ký bỏ sót. Mô hình hóa"
                            + " liên kết thành một thực thể riêng gắn @AuditTrail (mỗi liên kết một dòng); collection"
                            + " nghịch đảo (mappedBy) thì được phép.");
                }
                if (property.getValue() instanceof Component component) {
                    requireNoOwningCollection(mapped, component.getProperties());
                }
            }
        }

        private static String entityType(Class<?> mapped, Table table) {
            String schema = table.getSchema();
            if (schema == null || schema.isBlank()) {
                throw new IllegalStateException("Lớp " + mapped.getName() + " gắn @AuditTrail nhưng @Table không khai"
                        + " schema: entity_type của nhật ký là <schema>.<bảng>.");
            }
            String entityType = schema + "." + table.getName();
            if (entityType.length() > MAX_ENTITY_TYPE_LENGTH) {
                throw new IllegalStateException("Tên bảng " + entityType + " của " + mapped.getName() + " dài quá "
                        + MAX_ENTITY_TYPE_LENGTH + " ký tự (độ rộng cột plt.audit_log.entity_type).");
            }
            return entityType;
        }
    }
}
