package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import vn.mep.contracts.security.MeResponse;
import vn.mep.contracts.security.PrincipalKind;

/**
 * {@link CoreApiClient} trên {@code MockRestServiceServer} và một {@link OAuth2AuthorizedClientManager} giả: kiểm
 * client đính token vào header, đọc đúng JSON của lõi, và yêu cầu token theo registration và principal cố định mà không
 * cần security context (job của gateway không có request nên không có context). Đường token thật (Basic, form, cache)
 * do {@link CoreApiClientWiringTest} kiểm.
 */
class CoreApiClientTest {

    private static final String CORE_BASE_URL = "http://core.test";

    private static final String ME_JSON = """
            {"kind":"SERVICE","name":"mep-integration","permissions":["integration.callback:write"],"grants":[]}
            """;

    private final List<OAuth2AuthorizeRequest> authorizeRequests = new ArrayList<>();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void meSendsBearerTokenAndParsesResponse() {
        RestClient.Builder builder = RestClient.builder().baseUrl(CORE_BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CoreApiClient client = clientWith(builder);
        server.expect(requestTo("http://core.test/api/me"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andRespond(withSuccess(ME_JSON, MediaType.APPLICATION_JSON));

        MeResponse me = client.me();

        assertThat(me.kind()).isEqualTo(PrincipalKind.SERVICE);
        assertThat(me.name()).isEqualTo("mep-integration");
        assertThat(me.userId()).isNull();
        assertThat(me.tenantId()).isNull();
        assertThat(me.displayName()).isNull();
        assertThat(me.permissions()).containsExactly("integration.callback:write");
        assertThat(me.grants()).isEmpty();
        server.verify();
    }

    @Test
    void tokenIsRequestedForFixedRegistrationAndPrincipalWithoutSecurityContext() {
        RestClient.Builder builder = RestClient.builder().baseUrl(CORE_BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CoreApiClient client = clientWith(builder);
        server.expect(requestTo("http://core.test/api/me"))
                .andRespond(withSuccess(ME_JSON, MediaType.APPLICATION_JSON));
        SecurityContextHolder.clearContext();

        client.me();

        assertThat(authorizeRequests).singleElement().satisfies(request -> {
            assertThat(request.getClientRegistrationId()).isEqualTo("mep-core");
            assertThat(request.getPrincipal().getName()).isEqualTo("mep-integration");
        });
    }

    private CoreApiClient clientWith(RestClient.Builder builder) {
        OAuth2AuthorizedClientManager manager = request -> {
            authorizeRequests.add(request);
            return authorizedClient(request.getPrincipal().getName());
        };
        builder.requestInterceptor(CoreApiClientConfiguration.oauth2Interceptor(manager));
        return new CoreApiClient(builder.build());
    }

    private static OAuth2AuthorizedClient authorizedClient(String principalName) {
        ClientRegistration registration = ClientRegistration.withRegistrationId("mep-core")
                .clientId("mep-integration")
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenUri("http://keycloak.test/token")
                .build();
        OAuth2AccessToken token = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                "test-token",
                Instant.parse("2026-11-23T00:00:00Z"),
                Instant.parse("2026-11-23T00:05:00Z"));
        return new OAuth2AuthorizedClient(registration, principalName, token);
    }
}
