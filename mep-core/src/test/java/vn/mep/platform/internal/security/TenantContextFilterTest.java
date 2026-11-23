package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.TenantContext;

/**
 * Filter đặt {@link TenantContext} từ principal đã xác thực: chỉ người dùng mới có tenant, phạm vi đóng lại khi
 * request xong (kể cả khi lỗi), và ngoại lệ của phần còn lại của chuỗi đi qua nguyên vẹn.
 */
class TenantContextFilterTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");

    private final TenantContextFilter filter = new TenantContextFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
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
