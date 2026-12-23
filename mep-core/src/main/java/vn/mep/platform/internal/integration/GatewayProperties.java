package vn.mep.platform.internal.integration;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Đường từ core-worker sang integration-gateway ({@code mep.integration.gateway.*}, ADR 0049).
 *
 * @param baseUrl        địa chỉ gateway ({@code MEP_GATEWAY_URL})
 * @param tokenUri       endpoint token của Keycloak; trống thì suy từ issuer ({@code MEP_OIDC_TOKEN_URI} khi lõi gọi Keycloak bằng địa
 *                       chỉ khác issuer công khai)
 * @param clientId       client dịch vụ của worker ở Keycloak
 * @param clientSecret   bí mật của client đó ({@code MEP_WORKER_CLIENT_SECRET}); trống thì worker không gửi được việc nào
 * @param connectTimeout chờ kết nối tối đa
 * @param readTimeout    chờ trả lời tối đa
 */
@ConfigurationProperties("mep.integration.gateway")
record GatewayProperties(
        String baseUrl,
        @Nullable String tokenUri,
        @DefaultValue("mep-core-worker") String clientId,
        @Nullable String clientSecret,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("15s") Duration readTimeout) {

    boolean configured() {
        return clientSecret != null && !clientSecret.isBlank();
    }
}
