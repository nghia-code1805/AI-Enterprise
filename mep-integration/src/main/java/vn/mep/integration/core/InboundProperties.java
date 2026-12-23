package vn.mep.integration.core;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Token mà gateway nhận ({@code mep.security.*}, ADR 0049).
 *
 * @param issuer     issuer của realm Keycloak, khớp từng ký tự với {@code iss}
 * @param jwkSetUri  nơi lấy khóa kiểm chữ ký khi gateway gọi Keycloak bằng địa chỉ khác issuer công khai; trống thì suy từ issuer
 * @param audience   audience bắt buộc
 * @param coreClient {@code azp} được gửi việc: client của core-worker
 */
@ConfigurationProperties("mep.security")
record InboundProperties(String issuer, @Nullable String jwkSetUri, String audience, String coreClient) {

    String resolvedJwkSetUri() {
        return jwkSetUri == null || jwkSetUri.isBlank() ? issuer + "/protocol/openid-connect/certs" : jwkSetUri.strip();
    }
}
