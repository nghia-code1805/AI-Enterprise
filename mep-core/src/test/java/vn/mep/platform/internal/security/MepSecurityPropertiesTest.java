package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

class MepSecurityPropertiesTest {

    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");

    @Test
    void applicationYmlDeclaresCoreAudienceWebOriginAndIntegrationClient() throws IOException {
        MepSecurityProperties properties = bind(Map.of());

        assertThat(properties.audience()).isEqualTo("mep-core");
        assertThat(properties.permissionCacheTtl()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.corsAllowedOrigins()).containsExactly("http://localhost:4200");
        assertThat(properties.serviceClients()).containsOnlyKeys("mep-integration");
        assertThat(properties.serviceClients().get("mep-integration")).containsExactly("integration.callback:write");
        assertThat(properties.staticGrants()).isEmpty();
    }

    @Test
    void webOriginComesFromEnvironmentVariable() throws IOException {
        MepSecurityProperties properties = bind(Map.of("MEP_WEB_ORIGIN", "https://app.mep.example"));

        assertThat(properties.corsAllowedOrigins()).containsExactly("https://app.mep.example");
    }

    @Test
    void staticGrantsAreKeyedByUserIdAndKeepListOrder() throws IOException {
        MepSecurityProperties properties = bind(Map.of(
                "mep.security.static-grants." + USER + "[0]", "sales.order:read",
                "mep.security.static-grants." + USER + "[1]", "sales.order:create"));

        assertThat(properties.staticGrants()).containsOnlyKeys(USER);
        assertThat(properties.staticGrants().get(USER)).containsExactly("sales.order:read", "sales.order:create");
    }

    @Test
    void rejectsBlankAudienceNamingTheKey() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MepSecurityProperties(" ", List.of(), Duration.ofSeconds(60), Map.of(), Map.of()))
                .withMessageContaining("mep.security.audience");
    }

    @Test
    void rejectsNonPositivePermissionCacheTtlNamingTheKey() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MepSecurityProperties("mep-core", List.of(), Duration.ZERO, Map.of(), Map.of()))
                .withMessageContaining("mep.security.permission-cache-ttl");
    }

    /** Gắn {@code mep.security.*} từ {@code application.yml} thật; {@code overrides} đứng trước (như biến môi trường). */
    private static MepSecurityProperties bind(Map<String, Object> overrides) throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addLast(new MapPropertySource("overrides", overrides));
        new YamlPropertySourceLoader()
                .load("application.yml", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        return new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources))
                .bind("mep.security", MepSecurityProperties.class)
                .get();
    }
}
