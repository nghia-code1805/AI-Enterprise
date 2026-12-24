package vn.mep.platform.internal.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import auditfixtures.AuditFixtures;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.PostgreSQLDialect;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.audit.AuditHibernateConfiguration.AuditIntegrator;

/**
 * Các từ chối lúc khởi động của nhật ký thay đổi ({@link AuditIntegrator#auditedEntityTypes}): lớp gắn {@code @AuditTrail}
 * phải là {@code TenantEntity}, {@code @Table} phải có schema và không được có collection sở hữu. Dựng {@code Metadata}
 * thật của Hibernate từ các thực thể mẫu ở {@link AuditFixtures} (không cần database), nên kiểm đúng thứ lõi kiểm lúc dựng
 * {@code SessionFactory}.
 */
class AuditHibernateConfigurationTest {

    private static final String OWNING_COLLECTION_ADVICE = "thực thể riêng gắn @AuditTrail";

    @Test
    void mapsAnAuditedTenantEntityToSchemaAndTable() {
        Map<String, String> types = auditedTypes(AuditFixtures.Good.class);

        assertThat(types).containsExactly(Map.entry(AuditFixtures.Good.class.getName(), "tst.fx_good"));
    }

    @Test
    void onlyRedactedFieldsAreListedForRedaction() {
        assertThat(redacted(AuditFixtures.Redacted.class, AuditFixtures.Good.class))
                .containsExactly(Map.entry(AuditFixtures.Redacted.class.getName(), Set.of("secret")));
    }

    @Test
    void ignoresEntitiesWithoutAuditTrailEvenWhenTheyOwnACollection() {
        assertThat(auditedTypes(AuditFixtures.NotAudited.class)).isEmpty();
    }

    @Test
    void refusesAnAuditedEntityThatIsNotATenantEntity() {
        assertThatThrownBy(() -> auditedTypes(AuditFixtures.NotTenant.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(AuditFixtures.NotTenant.class.getName())
                .hasMessageContaining("TenantEntity");
    }

    @Test
    void refusesAnAuditedEntityWhoseTableHasNoSchema() {
        assertThatThrownBy(() -> auditedTypes(AuditFixtures.NoSchema.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(AuditFixtures.NoSchema.class.getName())
                .hasMessageContaining("schema");
    }

    @Test
    void refusesAnElementCollection() {
        assertThatThrownBy(() -> auditedTypes(AuditFixtures.ElementCollectionOwner.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(AuditFixtures.ElementCollectionOwner.class.getName())
                .hasMessageContaining("'tags'")
                .hasMessageContaining(OWNING_COLLECTION_ADVICE);
    }

    @Test
    void refusesTheOwningSideOfAManyToMany() {
        assertThatThrownBy(() -> auditedTypes(AuditFixtures.ManyToManyOwner.class, AuditFixtures.Child.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'children'")
                .hasMessageContaining(OWNING_COLLECTION_ADVICE);
    }

    @Test
    void refusesAOneToManyThatIsWrittenThroughAJoinColumn() {
        assertThatThrownBy(() -> auditedTypes(AuditFixtures.JoinColumnOwner.class, AuditFixtures.Child.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'children'")
                .hasMessageContaining(OWNING_COLLECTION_ADVICE);
    }

    @Test
    void refusesAnOwningCollectionInsideAnEmbeddable() {
        assertThatThrownBy(() -> auditedTypes(AuditFixtures.EmbeddedCollectionOwner.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'items'")
                .hasMessageContaining(OWNING_COLLECTION_ADVICE);
    }

    @Test
    void allowsAnInverseCollection() {
        Map<String, String> types = auditedTypes(AuditFixtures.InverseOwner.class, AuditFixtures.InverseChild.class);

        assertThat(types).containsExactly(Map.entry(AuditFixtures.InverseOwner.class.getName(), "tst.fx_inverse"));
    }

    /** Dựng {@code Metadata} từ {@code entities} (không kết nối database) rồi chạy bước kiểm của integrator. */
    private static Map<String, String> auditedTypes(Class<?>... entities) {
        return withMetadata(AuditIntegrator::auditedEntityTypes, entities);
    }

    private static Map<String, Set<String>> redacted(Class<?>... entities) {
        return withMetadata(AuditIntegrator::redactedProperties, entities);
    }

    private static <T> T withMetadata(Function<Metadata, T> read, Class<?>... entities) {
        StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
                .applySetting(AvailableSettings.DIALECT, PostgreSQLDialect.class.getName())
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", "false")
                .build();
        try {
            MetadataSources sources = new MetadataSources(registry);
            for (Class<?> entity : entities) {
                sources.addAnnotatedClass(entity);
            }
            Metadata metadata = sources.buildMetadata();
            return read.apply(metadata);
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }
}
