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

    // Người dùng mẫu của realm mep (infra/keycloak/realm-mep.json)
    private static final UUID ADMIN_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a0");
    private static final UUID SALES_A = USER;
    private static final UUID SALESMGR_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a2");
    private static final UUID ACCOUNTANT_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a3");
    private static final UUID CHIEF_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a4");
    private static final UUID ADMIN_B = UUID.fromString("0193a000-0000-7000-8000-0000000000b0");
    private static final UUID SALES_B = UUID.fromString("0193a000-0000-7000-8000-0000000000b1");

    @Test
    void applicationYmlDeclaresCoreAudienceWebOriginAndIntegrationClient() throws IOException {
        MepSecurityProperties properties = bind(Map.of());

        assertThat(properties.audience()).isEqualTo("mep-core");
        assertThat(properties.permissionCacheTtl()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.corsAllowedOrigins()).containsExactly("http://localhost:4200");
        assertThat(properties.serviceClients()).containsOnlyKeys("mep-integration");
        assertThat(properties.serviceClients().get("mep-integration"))
                .containsExactly("integration.callback:write", "integration.time-punch:write");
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

    /**
     * Profile dev cấp quyền cho bảy người dùng mẫu của realm {@code mep} (khóa là {@code sub} cố định của realm).
     * Quyền của {@code sales.a} là nền của test dùng token thật và profile {@code dev} ({@code KeycloakIT}) nên
     * ghim đủ; các người dùng khác ghim đủ bộ khóa và từng danh sách để đổi realm hay đổi quyền mà quên một bên
     * thì test đỏ.
     */
    @Test
    void applicationDevYmlGrantsSampleUsersOfRealmTheirPermissions() throws IOException {
        MepSecurityProperties properties = bind(Map.of(), "application-dev.yml");

        assertThat(properties.staticGrants())
                .containsOnlyKeys(ADMIN_A, SALES_A, SALESMGR_A, ACCOUNTANT_A, CHIEF_A, ADMIN_B, SALES_B);
        assertThat(properties.staticGrants().get(SALES_A))
                .containsExactly("sales.quote:create", "sales.order:read", "sales.order:create");
        assertThat(properties.staticGrants().get(SALESMGR_A))
                .containsExactly(
                        "sales.order:read",
                        "sales.order:approve",
                        "masterdata.customer:read",
                        "masterdata.customer:approve",
                        "masterdata.customer:cancel",
                        "masterdata.customer-credit-limit:update");
        assertThat(properties.staticGrants().get(ACCOUNTANT_A))
                .containsExactly(
                        "accounting.journal:read",
                        "accounting.journal:create",
                        "accounting.period:read",
                        "accounting.posting-rule:read",
                        "accounting.posting-event:read",
                        "accounting.posting-event:post",
                        "accounting.open-item:read",
                        "accounting.open-item:update",
                        "accounting.netting:read",
                        "accounting.netting:create",
                        "accounting.fixed-asset:read",
                        "accounting.fixed-asset:update",
                        "accounting.asset-acquisition:read",
                        "accounting.asset-acquisition:create",
                        "accounting.depreciation:read",
                        "accounting.depreciation:create",
                        "accounting.asset-disposal:read",
                        "accounting.asset-disposal:create",
                        "accounting.deferred-expense:read",
                        "accounting.deferred-expense:update",
                        "accounting.expense-recognition:read",
                        "accounting.expense-recognition:create",
                        "accounting.allocation:read",
                        "accounting.allocation:create",
                        "accounting.vat-deduction:read",
                        "accounting.vat-deduction:create",
                        "accounting.fx-revaluation:read",
                        "accounting.fx-revaluation:create",
                        "accounting.closing:read",
                        "accounting.closing:create",
                        "accounting.opening-balance:read",
                        "accounting.opening-balance:create",
                        "accounting.financial-statement:read",
                        "accounting.financial-statement:export",
                        "masterdata.currency:read",
                        "masterdata.exchange-rate:read",
                        "masterdata.exchange-rate:create",
                        "finance.cash-account:read",
                        "finance.cash-account:create",
                        "finance.cash-account:update",
                        "finance.receipt:read",
                        "finance.payment:read",
                        "finance.payment:create",
                        "finance.bank-statement:read",
                        "finance.bank-statement:create",
                        "finance.bank-statement:update",
                        "accounting.account:read",
                        "accounting.account:create",
                        "masterdata.customer:read",
                        "masterdata.supplier:read",
                        "masterdata.supplier-bank-account:read",
                        "masterdata.supplier-bank-account:update",
                        "masterdata.customer-bank-account:read",
                        "masterdata.customer-bank-account:update",
                        "masterdata.customer-supplier-link:read",
                        "masterdata.customer-supplier-link:create",
                        "masterdata.customer-supplier-link:cancel");
        assertThat(properties.staticGrants().get(CHIEF_A))
                .containsExactly(
                        "accounting.journal:read",
                        "accounting.journal:approve",
                        "accounting.period:read",
                        "accounting.period:create",
                        "accounting.period:approve",
                        "accounting.period:reopen",
                        "accounting.posting-rule:read",
                        "accounting.posting-rule:create",
                        "accounting.posting-rule:update",
                        "accounting.posting-event:read",
                        "accounting.posting-event:post",
                        "accounting.posting-event:cancel",
                        "accounting.open-item:read",
                        "accounting.open-item:update",
                        "accounting.open-item:cancel",
                        "accounting.netting:read",
                        "accounting.netting:approve",
                        "accounting.fixed-asset:read",
                        "accounting.asset-acquisition:read",
                        "accounting.asset-acquisition:approve",
                        "accounting.depreciation:read",
                        "accounting.depreciation:approve",
                        "accounting.asset-disposal:read",
                        "accounting.asset-disposal:approve",
                        "accounting.deferred-expense:read",
                        "accounting.expense-recognition:read",
                        "accounting.expense-recognition:approve",
                        "accounting.allocation:read",
                        "accounting.allocation:approve",
                        "accounting.vat-deduction:read",
                        "accounting.vat-deduction:approve",
                        "accounting.fx-revaluation:read",
                        "accounting.fx-revaluation:approve",
                        "accounting.closing:read",
                        "accounting.closing:approve",
                        "accounting.opening-balance:read",
                        "accounting.opening-balance:approve",
                        "accounting.financial-statement:read",
                        "accounting.financial-statement:export",
                        "platform.document-integrity:read",
                        "masterdata.currency:read",
                        "masterdata.currency:create",
                        "masterdata.currency:update",
                        "masterdata.exchange-rate:read",
                        "masterdata.exchange-rate:create",
                        "finance.cash-account:read",
                        "finance.receipt:read",
                        "finance.receipt:approve",
                        "finance.payment:read",
                        "finance.payment:approve",
                        "finance.bank-statement:read",
                        "masterdata.supplier-bank-account:read",
                        "masterdata.customer-bank-account:read",
                        "accounting.account:read",
                        "accounting.account:create",
                        "accounting.account:update",
                        "masterdata.customer:read",
                        "masterdata.customer:approve",
                        "masterdata.supplier:read",
                        "masterdata.supplier:approve",
                        "masterdata.customer:cancel",
                        "masterdata.customer-credit-limit:update",
                        "masterdata.customer-credit-limit:approve",
                        "masterdata.supplier:cancel",
                        "masterdata.customer-supplier-link:read",
                        "masterdata.customer-supplier-link:approve",
                        "masterdata.customer-supplier-link:update",
                        "masterdata.customer-supplier-link:cancel");
        assertThat(properties.staticGrants().get(ADMIN_A))
                .isEqualTo(properties.staticGrants().get(ADMIN_B));
        assertThat(properties.staticGrants().get(ADMIN_A))
                .containsExactly(
                        "platform.user:read",
                        "platform.user:create",
                        "platform.user:update",
                        "platform.role:read",
                        "platform.role:create",
                        "platform.role:update",
                        "platform.user-role:read",
                        "platform.user-role:create",
                        "platform.user-role:cancel",
                        "masterdata.org-unit:read",
                        "masterdata.org-unit:create",
                        "masterdata.org-unit:update",
                        "masterdata.uom:read",
                        "masterdata.uom:create",
                        "masterdata.uom:update",
                        "masterdata.warehouse:read",
                        "masterdata.warehouse:create",
                        "masterdata.warehouse:update",
                        "masterdata.location:read",
                        "masterdata.location:create",
                        "masterdata.location:update",
                        "masterdata.item:read",
                        "masterdata.item:create",
                        "masterdata.item:update",
                        "masterdata.uom-conversion:read",
                        "masterdata.uom-conversion:create",
                        "masterdata.uom-conversion:update",
                        "accounting.account:read",
                        "masterdata.customer:read",
                        "masterdata.customer:create",
                        "masterdata.customer:update",
                        "masterdata.supplier:read",
                        "masterdata.supplier:create",
                        "masterdata.supplier:update",
                        "masterdata.customer:cancel",
                        "masterdata.supplier:cancel");
        assertThat(properties.staticGrants().get(SALES_A))
                .isEqualTo(properties.staticGrants().get(SALES_B));
        // Phần còn lại của cấu hình vẫn lấy từ application.yml
        assertThat(properties.audience()).isEqualTo("mep-core");
    }

    @Test
    void rejectsBlankAudienceNamingTheKey() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MepSecurityProperties(
                        " ", List.of(), Duration.ofSeconds(60), Map.of(), Map.of(), List.of("mep-web"), null))
                .withMessageContaining("mep.security.audience");
    }

    @Test
    void rejectsNonPositivePermissionCacheTtlNamingTheKey() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MepSecurityProperties(
                        "mep-core", List.of(), Duration.ZERO, Map.of(), Map.of(), List.of("mep-web"), null))
                .withMessageContaining("mep.security.permission-cache-ttl");
    }

    @Test
    void productionDefaultAllowsOnlyTheWebClientForUsersAndLeavesJwkSetUriUnset() throws IOException {
        MepSecurityProperties properties = bind(Map.of());

        assertThat(properties.userClients()).containsExactly("mep-web");
        assertThat(properties.jwkSetUri()).isNull();
    }

    @Test
    void profileDevAddsTheDevCliClientToTheAllowlist() throws IOException {
        MepSecurityProperties properties = bind(Map.of(), "application-dev.yml");

        assertThat(properties.userClients()).containsExactly("mep-web", "mep-dev-cli");
    }

    @Test
    void jwkSetUriComesFromEnvironmentVariableAndEmptyMeansUnset() throws IOException {
        assertThat(bind(Map.of("MEP_OIDC_JWK_SET_URI", "http://keycloak:8080/realms/mep/protocol/openid-connect/certs"))
                        .jwkSetUri())
                .isEqualTo("http://keycloak:8080/realms/mep/protocol/openid-connect/certs");
        // Compose hay đặt biến rỗng (${MEP_OIDC_JWK_SET_URI:-}): rỗng là "không khai", quay về URL suy từ issuer.
        assertThat(bind(Map.of("MEP_OIDC_JWK_SET_URI", "")).jwkSetUri()).isNull();
    }

    @Test
    void rejectsEmptyUserClientsNamingTheKey() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MepSecurityProperties(
                        "mep-core", List.of(), Duration.ofSeconds(60), Map.of(), Map.of(), List.of(), null))
                .withMessageContaining("mep.security.user-clients");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MepSecurityProperties(
                        "mep-core", List.of(), Duration.ofSeconds(60), Map.of(), Map.of(), List.of(" "), null))
                .withMessageContaining("mep.security.user-clients");
    }

    @Test
    void rejectsJwkSetUriThatIsNotAnAbsoluteHttpUrl() {
        for (String bad : List.of("keycloak/certs", "ftp://keycloak/certs", "file:///etc/passwd", "http://")) {
            assertThatIllegalArgumentException()
                    .as(bad)
                    .isThrownBy(() -> new MepSecurityProperties(
                            "mep-core", List.of(), Duration.ofSeconds(60), Map.of(), Map.of(), List.of("mep-web"), bad))
                    .withMessageContaining("mep.security.jwk-set-uri");
        }
    }

    /**
     * Gắn {@code mep.security.*} từ {@code application.yml} thật; {@code overrides} đứng trước (như biến môi trường),
     * rồi tới {@code profileResources} (file của profile, đứng trước file chung như Spring Boot nạp).
     */
    private static MepSecurityProperties bind(Map<String, Object> overrides, String... profileResources)
            throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addLast(new MapPropertySource("overrides", overrides));
        for (String resource : profileResources) {
            new YamlPropertySourceLoader()
                    .load(resource, new ClassPathResource(resource))
                    .forEach(sources::addLast);
        }
        new YamlPropertySourceLoader()
                .load("application.yml", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        return new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources))
                .bind("mep.security", MepSecurityProperties.class)
                .get();
    }
}
