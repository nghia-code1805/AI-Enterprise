package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.internal.web.ApiProblems;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.TenantContext;

/**
 * Filter đặt {@link TenantContext} từ principal đã xác thực: chỉ người dùng mới có tenant, phạm vi đóng lại khi
 * request xong (kể cả khi lỗi), và ngoại lệ của phần còn lại của chuỗi đi qua nguyên vẹn.
 */
class TenantContextFilterTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");

    /** Tenant đang hoạt động; test đặt rỗng để thử tenant bị từ chối. */
    private final Set<UUID> activeTenants = new HashSet<>(Set.of(TENANT));

    private final TenantContextFilter filter = new TenantContextFilter(
            activeTenants::contains, new ApiProblems(JsonMapper.builder().build(), new SimpleMeterRegistry()));
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void userRequestRunsInsideTokenTenantScopeAndScopeEndsAfterwards() throws Exception {
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));
        List<Optional<UUID>> seen = new ArrayList<>();

        filter.doFilter(request, response, (req, res) -> {
            seen.add(TenantContext.currentTenantId());
            seen.add(TenantContext.currentUserId());
        });

        assertThat(seen).containsExactly(Optional.of(TENANT), Optional.of(USER));
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void serviceClientRequestRunsWithoutTenant() throws Exception {
        authenticate(new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())));
        List<Optional<UUID>> seen = new ArrayList<>();

        filter.doFilter(request, response, (req, res) -> seen.add(TenantContext.currentTenantId()));

        assertThat(seen).containsExactly(Optional.empty());
    }

    @Test
    void anonymousRequestRunsWithoutTenant() throws Exception {
        List<Optional<UUID>> seen = new ArrayList<>();
        filter.doFilter(request, response, (req, res) -> seen.add(TenantContext.currentTenantId()));
        SecurityContextHolder.getContext()
                .setAuthentication(new AnonymousAuthenticationToken(
                        "key", "anonymous", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
        filter.doFilter(
                new MockHttpServletRequest("GET", "/api/test"),
                response,
                (req, res) -> seen.add(TenantContext.currentTenantId()));

        assertThat(seen).containsExactly(Optional.empty(), Optional.empty());
    }

    @Test
    void servletExceptionFromChainPropagatesUnchangedAndScopeEnds() {
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));
        ServletException failure = new ServletException("loi servlet");

        assertThatThrownBy(() -> filter.doFilter(request, response, throwing(failure)))
                .isSameAs(failure);
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void ioExceptionFromChainPropagatesUnchangedAndScopeEnds() {
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));
        IOException failure = new IOException("loi vao ra");

        assertThatThrownBy(() -> filter.doFilter(request, response, throwing(failure)))
                .isSameAs(failure);
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void runtimeExceptionFromChainPropagatesUnchangedAndScopeEnds() {
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));
        IllegalStateException failure = new IllegalStateException("loi nghiep vu");

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
                    throw failure;
                }))
                .isSameAs(failure);
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    // ---- Trạng thái tenant (ADR 0021) ----

    @Test
    void inactiveTenantIsRejectedWithProblemBodyAndTheChainDoesNotRun() throws Exception {
        activeTenants.clear();
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));
        List<Optional<UUID>> seen = new ArrayList<>();

        filter.doFilter(request, response, (req, res) -> seen.add(TenantContext.currentTenantId()));

        assertThat(seen).as("chuỗi filter không được chạy tiếp").isEmpty();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getContentAsString())
                .contains("\"code\":\"MEP-PLT-TENANT-INACTIVE\"")
                .doesNotContain(TENANT.toString());
        assertThat(TenantContext.currentTenantId()).isEmpty();
        assertThat(MDC.get("tenantId")).isNull();
    }

    @Test
    void statusIsAskedInsideTheTenantScopeOfTheRequest() throws Exception {
        List<Optional<UUID>> seenByCheck = new ArrayList<>();
        TenantContextFilter probing = new TenantContextFilter(
                tenant -> {
                    seenByCheck.add(TenantContext.currentTenantId());
                    return true;
                },
                new ApiProblems(JsonMapper.builder().build(), new SimpleMeterRegistry()));
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));

        probing.doFilter(request, response, (req, res) -> {});

        assertThat(seenByCheck).containsExactly(Optional.of(TENANT));
    }

    @Test
    void serviceClientAndAnonymousAreNotAskedAboutTenantStatus() throws Exception {
        activeTenants.clear();
        authenticate(new MepAuthenticationToken(new ServiceClient("mep-ops", Set.of())));
        List<Optional<UUID>> seen = new ArrayList<>();

        filter.doFilter(request, response, (req, res) -> seen.add(TenantContext.currentTenantId()));

        assertThat(seen).containsExactly(Optional.empty());
        assertThat(response.getStatus()).isEqualTo(200);
    }

    // ---- MDC cho log (M6, ADR 0019): tenantId, userId (UUID dạng chuỗi), gỡ về giá trị trước đó ----

    @Test
    void userRequestHasTenantIdAndUserIdInMdcWhileHandledAndNotAfterwards() throws Exception {
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));
        List<Map<String, String>> seen = new ArrayList<>();

        filter.doFilter(request, response, (req, res) -> seen.add(contextOrEmpty()));

        assertThat(seen).hasSize(1);
        assertThat(seen.getFirst())
                .containsEntry("tenantId", TENANT.toString())
                .containsEntry("userId", USER.toString())
                .doesNotContainKey("actor");
        assertThat(MDC.get("tenantId")).isNull();
        assertThat(MDC.get("userId")).isNull();
    }

    @Test
    void mdcOnlyCarriesUuidsNeverNamesOrEmails() throws Exception {
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "Nguyễn Văn A", Set.of())));
        List<Map<String, String>> seen = new ArrayList<>();

        filter.doFilter(request, response, (req, res) -> seen.add(contextOrEmpty()));

        assertThat(seen.getFirst().values())
                .allSatisfy(value -> assertThat(value).matches("[0-9a-f-]{36}"));
    }

    @Test
    void serviceClientAndAnonymousRequestsHaveNoTenantOrUserInMdc() throws Exception {
        List<Map<String, String>> seen = new ArrayList<>();
        authenticate(new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())));
        filter.doFilter(request, response, (req, res) -> seen.add(contextOrEmpty()));
        SecurityContextHolder.clearContext();
        filter.doFilter(
                new MockHttpServletRequest("GET", "/api/test"), response, (req, res) -> seen.add(contextOrEmpty()));

        assertThat(seen).hasSize(2);
        assertThat(seen).allSatisfy(map -> assertThat(map).doesNotContainKeys("tenantId", "userId"));
    }

    @Test
    void previousMdcValuesAreRestoredAfterNormalCompletion() throws Exception {
        MDC.put("tenantId", "truoc-tenant");
        MDC.put("userId", "truoc-user");
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));

        filter.doFilter(request, response, (req, res) -> {});

        assertThat(MDC.get("tenantId")).isEqualTo("truoc-tenant");
        assertThat(MDC.get("userId")).isEqualTo("truoc-user");
    }

    @Test
    void mdcIsRestoredEvenWhenChainFails() {
        MDC.put("tenantId", "truoc-tenant");
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
                    throw new IllegalStateException("loi");
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get("tenantId")).isEqualTo("truoc-tenant");
        assertThat(MDC.get("userId")).isNull();

        assertThatThrownBy(() -> filter.doFilter(request, response, throwing(new IOException("vao ra"))))
                .isInstanceOf(IOException.class);
        assertThat(MDC.get("tenantId")).isEqualTo("truoc-tenant");
        assertThat(MDC.get("userId")).isNull();

        assertThatThrownBy(() -> filter.doFilter(request, response, throwing(new ServletException("servlet"))))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.get("tenantId")).isEqualTo("truoc-tenant");
        assertThat(MDC.get("userId")).isNull();
    }

    @Test
    void mdcDoesNotLeakToTheNextRequestOnTheSameThread() throws Exception {
        authenticate(new MepAuthenticationToken(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of())));
        filter.doFilter(request, response, (req, res) -> {});
        SecurityContextHolder.clearContext();
        List<Map<String, String>> next = new ArrayList<>();

        filter.doFilter(
                new MockHttpServletRequest("GET", "/api/test"), response, (req, res) -> next.add(contextOrEmpty()));

        assertThat(next.getFirst()).doesNotContainKeys("tenantId", "userId");
    }

    private static Map<String, String> contextOrEmpty() {
        Map<String, String> copy = MDC.getCopyOfContextMap();
        return copy == null ? Map.of() : copy;
    }

    private static void authenticate(MepAuthenticationToken authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static FilterChain throwing(Exception failure) {
        return (req, res) -> {
            if (failure instanceof IOException io) {
                throw io;
            }
            throw (ServletException) failure;
        };
    }
}
