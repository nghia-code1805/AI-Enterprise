package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;

/**
 * Địa chỉ endpoint token mà gateway gọi: suy từ {@code MEP_OIDC_ISSUER}, hoặc {@code MEP_OIDC_TOKEN_URI} (tùy chọn) khi có.
 * Cần khi docker compose cho gateway gọi Keycloak bằng tên mạng nội bộ ({@code http://keycloak:8080/...}) trong khi
 * {@code iss} của token vẫn là địa chỉ công khai ({@code http://localhost:8280/...}) mà lõi kiểm. Nạp {@code application.yml}
 * thật qua {@code SpringApplication} với biến môi trường giả; biến đặt rỗng (mẫu compose {@code ${VAR:-}}) tính là không đặt.
 */
class GatewayTokenUriConfigurationTest {

    private static final String TOKEN_URI_KEY = "spring.security.oauth2.client.provider.mep-core.token-uri";

    @Test
    void defaultsToTheDevKeycloakRealm() {
        assertThat(tokenUri(Map.of())).isEqualTo("http://localhost:8280/realms/mep/protocol/openid-connect/token");
    }

    @Test
    void derivesFromTheIssuerWhenNoOverride() {
        assertThat(tokenUri(Map.of("MEP_OIDC_ISSUER", "https://sso.mep.example/realms/mep")))
                .isEqualTo("https://sso.mep.example/realms/mep/protocol/openid-connect/token");
    }

    @Test
    void tokenUriOverrideWinsOverTheIssuer() {
        assertThat(tokenUri(Map.of(
                        "MEP_OIDC_ISSUER", "http://localhost:8280/realms/mep",
                        "MEP_OIDC_TOKEN_URI", "http://keycloak:8080/realms/mep/protocol/openid-connect/token")))
                .isEqualTo("http://keycloak:8080/realms/mep/protocol/openid-connect/token");
    }

    @Test
    void emptyTokenUriOverrideFallsBackToTheIssuer() {
        assertThat(tokenUri(Map.of("MEP_OIDC_TOKEN_URI", "", "MEP_OIDC_ISSUER", "https://sso.mep.example/realms/mep")))
                .isEqualTo("https://sso.mep.example/realms/mep/protocol/openid-connect/token");
    }

    @Configuration(proxyBeanMethods = false)
    static class Empty {}

    private static String tokenUri(Map<String, Object> environmentVariables) {
        ConfigurableEnvironment environment = new StandardEnvironment() {
            @Override
            public Map<String, Object> getSystemEnvironment() {
                return environmentVariables;
            }
        };
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .environment(environment)
                .run()) {
            return context.getEnvironment().getRequiredProperty(TOKEN_URI_KEY);
        }
    }
}
