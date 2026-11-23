package vn.mep.integration.core;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.web.client.RestClient;

/**
 * Dựng đường gọi lõi bằng token client credentials (ADR 0013): gateway là client {@code mep-integration} của Keycloak,
 * lấy token cho audience {@code mep-core} rồi đính vào mọi request sang lõi.
 * <p>
 * Registration {@value #REGISTRATION_ID} khai ở {@code spring.security.oauth2.client.*} bằng {@code token-uri} tường
 * minh, không dùng {@code issuer-uri}: {@code issuer-uri} bắt Spring gọi Keycloak ngay lúc khởi động để đọc metadata,
 * còn {@code token-uri} thì gateway khởi động được khi Keycloak chưa chạy và chỉ gọi nó ở lần cần token đầu tiên.
 * Xác thực client bằng {@code client_secret_basic} (mặc định của Keycloak cho client confidential).
 * <p>
 * Gateway chạy job không có request đến, nên không có security context: manager là
 * {@link AuthorizedClientServiceOAuth2AuthorizedClientManager} (không cần request), principal cố định, token lưu trong
 * {@link OAuth2AuthorizedClientService} (bộ nhớ, mỗi bản gateway tự lấy token) và dùng lại đến lúc sắp hết hạn.
 */
@Configuration(proxyBeanMethods = false)
class CoreApiClientConfiguration {

    /** Id registration trong {@code spring.security.oauth2.client.registration}. */
    static final String REGISTRATION_ID = "mep-core";

    /** Principal cố định của mọi lần lấy token: khóa lưu token trong {@link OAuth2AuthorizedClientService}. */
    static final String PRINCIPAL_NAME = "mep-integration";

    @Bean
    OAuth2AuthorizedClientManager coreAuthorizedClientManager(
            ClientRegistrationRepository clientRegistrations, OAuth2AuthorizedClientService authorizedClients) {
        AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(clientRegistrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials()
                .build());
        return manager;
    }

    @Bean
    CoreApiClient coreApiClient(
            RestClient.Builder restClientBuilder,
            OAuth2AuthorizedClientManager coreAuthorizedClientManager,
            OAuth2AuthorizedClientService authorizedClients,
            @Value("${mep.core.base-url}") String coreBaseUrl) {
        OAuth2ClientHttpRequestInterceptor interceptor = oauth2Interceptor(coreAuthorizedClientManager);
        // Lõi trả 401 invalid_token (token bị thu hồi, Keycloak đổi khóa): bỏ token đã lưu để lần gọi sau lấy token mới
        // ngay, thay vì dùng lại token hỏng đến hết hạn.
        interceptor.setAuthorizationFailureHandler(
                OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(authorizedClients));
        return new CoreApiClient(restClientBuilder
                .baseUrl(coreBaseUrl)
                .requestInterceptor(interceptor)
                .build());
    }

    /**
     * Interceptor đính {@code Authorization: Bearer} của registration {@value #REGISTRATION_ID} với principal cố định.
     * Cả hai resolver không đọc request hay {@code SecurityContextHolder}, nên dùng được trong job không có request.
     */
    static OAuth2ClientHttpRequestInterceptor oauth2Interceptor(OAuth2AuthorizedClientManager manager) {
        // Principal do chính Spring dựng cho trường hợp "dịch vụ tự gọi, không có người dùng" (cách principal(String)).
        Authentication principal = OAuth2AuthorizeRequest.withClientRegistrationId(REGISTRATION_ID)
                .principal(PRINCIPAL_NAME)
                .build()
                .getPrincipal();
        OAuth2ClientHttpRequestInterceptor interceptor = new OAuth2ClientHttpRequestInterceptor(manager);
        interceptor.setClientRegistrationIdResolver(request -> REGISTRATION_ID);
        interceptor.setPrincipalResolver(request -> principal);
        return interceptor;
    }
}
