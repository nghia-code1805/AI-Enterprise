package vn.mep.integration.core;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * Cho phép đặt địa chỉ endpoint token của Keycloak riêng bằng {@code MEP_OIDC_TOKEN_URI} (tùy chọn), khác với issuer: docker
 * compose cho gateway gọi Keycloak bằng tên mạng nội bộ ({@code http://keycloak:8080/realms/mep/protocol/openid-connect/token}) trong
 * khi {@code iss} của token vẫn là địa chỉ công khai ({@code http://localhost:8280/realms/mep}) mà lõi kiểm từng ký tự. Không có
 * biến thì {@code application.yml} suy từ {@code MEP_OIDC_ISSUER}.
 * <p>
 * Làm bằng bộ xử lý môi trường thay vì placeholder lồng nhau ở {@code application.yml} vì biến đặt rỗng (mẫu compose
 * {@code ${MEP_OIDC_TOKEN_URI:-}}) sẽ thành token-uri rỗng thay vì quay về giá trị suy từ issuer; ở đây rỗng hay toàn khoảng trắng
 * tính là không đặt. Nguồn thêm vào đứng đầu: biến môi trường đã được người vận hành chọn tường minh nên thắng giá trị suy ra.
 */
public final class OidcTokenUriEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String VARIABLE_PROPERTY = "mep.oidc.token.uri";

    static final String TOKEN_URI_PROPERTY = "spring.security.oauth2.client.provider.mep-core.token-uri";

    private static final String SOURCE_NAME = "mepOidcTokenUri";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String tokenUri = environment.getProperty(VARIABLE_PROPERTY);
        if (!StringUtils.hasText(tokenUri)) {
            return;
        }
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(SOURCE_NAME, Map.of(TOKEN_URI_PROPERTY, tokenUri.strip())));
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
