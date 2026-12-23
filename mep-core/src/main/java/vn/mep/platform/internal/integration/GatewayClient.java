package vn.mep.platform.internal.integration;

import io.micrometer.observation.ObservationRegistry;
import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import vn.mep.contracts.IntegrationHeaders;
import vn.mep.platform.internal.integration.IntegrationJobStore.ClaimedJob;
import vn.mep.platform.internal.json.PlatformJson;

/**
 * Gọi {@code POST /api/integration/jobs} của integration-gateway bằng token client credentials của {@code mep-core-worker} (ADR 0049).
 * Khóa idempotency là id của việc nên gửi lại không làm hai lần. Gọi <b>ngoài</b> transaction.
 */
@Component
@Profile("worker")
@EnableConfigurationProperties(GatewayProperties.class)
class GatewayClient {

    private static final String REGISTRATION_ID = "mep-gateway";
    private static final int UNAUTHORIZED = 401;

    private final GatewayProperties properties;
    private final PlatformJson json;
    private final RestClient gateway;
    private final InMemoryOAuth2AuthorizedClientService authorizedClients;
    private final AuthorizedClientServiceOAuth2AuthorizedClientManager tokens;

    GatewayClient(
            GatewayProperties properties,
            PlatformJson json,
            ObservationRegistry observations,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
        this.properties = properties;
        this.json = json;
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .build());
        requests.setReadTimeout(properties.readTimeout());
        this.gateway = RestClient.builder()
                .requestFactory(requests)
                .observationRegistry(observations)
                .baseUrl(properties.baseUrl())
                .build();

        String tokenUri = properties.tokenUri() == null || properties.tokenUri().isBlank()
                ? issuer + "/protocol/openid-connect/token"
                : properties.tokenUri();
        InMemoryClientRegistrationRepository registrations =
                new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId(REGISTRATION_ID)
                        .clientId(properties.clientId())
                        .clientSecret(Objects.requireNonNullElse(properties.clientSecret(), ""))
                        .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                        .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                        .tokenUri(tokenUri)
                        .build());
        // Client token mặc định của Spring Security không có timeout; dựng lại với cùng converter và bộ xử lý lỗi của
        // nó.
        RestClientClientCredentialsTokenResponseClient tokenClient =
                new RestClientClientCredentialsTokenResponseClient();
        tokenClient.setRestClient(RestClient.builder()
                .requestFactory(requests)
                .observationRegistry(observations)
                .configureMessageConverters(converters -> {
                    converters.addCustomConverter(new FormHttpMessageConverter());
                    converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter());
                })
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build());
        this.authorizedClients = new InMemoryOAuth2AuthorizedClientService(registrations);
        this.tokens = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        this.tokens.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials(credentials -> credentials.accessTokenResponseClient(tokenClient))
                .build());
    }

    /** Đã có bí mật để xin token chưa. */
    boolean configured() {
        return properties.configured();
    }

    /**
     * Gửi một việc; trả về bình thường khi gateway đã nhận (2xx).
     *
     * @throws org.springframework.web.client.RestClientException gateway không với tới được, hoặc trả lỗi
     * @throws org.springframework.security.oauth2.core.OAuth2AuthorizationException không lấy được token
     */
    void send(UUID tenantId, ClaimedJob job) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jobId", job.id());
        body.put("jobType", job.jobType());
        body.put("tenantId", tenantId);
        body.put("payload", json.read(job.payload(), Object.class));
        try {
            gateway.post()
                    .uri("/api/integration/jobs")
                    .header(IntegrationHeaders.IDEMPOTENCY_KEY, job.id().toString())
                    .headers(headers -> headers.setBearerAuth(token()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.write(body))
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == UNAUTHORIZED) {
                // Token bị thu hồi hoặc Keycloak đổi khóa: bỏ token đã lưu để lần sau xin token mới.
                authorizedClients.removeAuthorizedClient(REGISTRATION_ID, properties.clientId());
            }
            throw e;
        }
    }

    private String token() {
        OAuth2AuthorizedClient client =
                tokens.authorize(OAuth2AuthorizeRequest.withClientRegistrationId(REGISTRATION_ID)
                        .principal(properties.clientId())
                        .build());
        if (client == null) {
            throw new IllegalStateException("Không xin được token của client " + properties.clientId());
        }
        return client.getAccessToken().getTokenValue();
    }
}
