package vn.mep.platform.internal.security;

import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagerFactory;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.authorization.DefaultAuthorizationManagerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/**
 * Bước kiểm quyền của {@code @PreAuthorize("hasAuthority(...)")} có thêm đăng nhập hai lớp (ADR 0023, mục 3 và 4).
 * Mọi biểu thức khác dùng bản mặc định của Spring Security; chỉ {@code hasAuthority}, {@code hasAnyAuthority} và {@code hasAllAuthorities} được bọc.
 * <p>
 * Sau khi bản mặc định cho qua (người dùng giữ quyền), tùy principal:
 * <ul>
 *   <li>{@link CurrentUser}: quyền không cần MFA thì qua; quyền cần MFA mà token đã thỏa ({@code mfaSatisfied}) thì qua;
 *       chưa thỏa thì ném {@link MfaRequiredException} (401 step-up, không phải 403). Với {@code hasAnyAuthority}, chỉ cần
 *       một quyền đang giữ mà không cần MFA là đủ qua.</li>
 *   <li>{@link ServiceClient}: client dịch vụ không có người gõ mã nên không dùng được quyền cần MFA: từ chối (403).
 *       Cấu hình lỡ cấp quyền đó cho client dịch vụ cũng thất bại theo hướng đóng ở đây.</li>
 *   <li>{@link SystemActor}: phần việc của worker tự chạy, không có đăng nhập tương tác: giữ nguyên.</li>
 * </ul>
 * Người không giữ quyền không đi tới bước này: bản mặc định đã từ chối nên vẫn là 403, không lộ việc quyền cần MFA.
 */
final class MfaAuthorizationManagerFactory implements AuthorizationManagerFactory<MethodInvocation> {

    private final DefaultAuthorizationManagerFactory<MethodInvocation> delegate =
            new DefaultAuthorizationManagerFactory<>();
    // Tra cứu lười: bean method security dựng rất sớm, chưa nên kéo JdbcClient và cấu hình vào lúc đó.
    private final Supplier<MfaPermissionCatalog> catalog;
    private final BooleanSupplier enabled;

    MfaAuthorizationManagerFactory(Supplier<MfaPermissionCatalog> catalog, BooleanSupplier enabled) {
        this.catalog = catalog;
        this.enabled = enabled;
    }

    @Override
    public AuthorizationManager<MethodInvocation> hasAuthority(String authority) {
        return guard(delegate.hasAuthority(authority), List.of(authority), false);
    }

    @Override
    public AuthorizationManager<MethodInvocation> hasAnyAuthority(String... authorities) {
        return guard(delegate.hasAnyAuthority(authorities), Arrays.asList(authorities), false);
    }

    @Override
    public AuthorizationManager<MethodInvocation> hasAllAuthorities(String... authorities) {
        return guard(delegate.hasAllAuthorities(authorities), Arrays.asList(authorities), true);
    }

    @Override
    public AuthorizationManager<MethodInvocation> permitAll() {
        return delegate.permitAll();
    }

    @Override
    public AuthorizationManager<MethodInvocation> denyAll() {
        return delegate.denyAll();
    }

    @Override
    public AuthorizationManager<MethodInvocation> hasRole(String role) {
        return delegate.hasRole(role);
    }

    @Override
    public AuthorizationManager<MethodInvocation> hasAnyRole(String... roles) {
        return delegate.hasAnyRole(roles);
    }

    @Override
    public AuthorizationManager<MethodInvocation> hasAllRoles(String... roles) {
        return delegate.hasAllRoles(roles);
    }

    @Override
    public AuthorizationManager<MethodInvocation> authenticated() {
        return delegate.authenticated();
    }

    @Override
    public AuthorizationManager<MethodInvocation> fullyAuthenticated() {
        return delegate.fullyAuthenticated();
    }

    @Override
    public AuthorizationManager<MethodInvocation> rememberMe() {
        return delegate.rememberMe();
    }

    @Override
    public AuthorizationManager<MethodInvocation> anonymous() {
        return delegate.anonymous();
    }

    private AuthorizationManager<MethodInvocation> guard(
            AuthorizationManager<MethodInvocation> base, List<String> wanted, boolean all) {
        return (Supplier<? extends Authentication> authentication, MethodInvocation invocation) -> {
            AuthorizationResult result = base.authorize(authentication, invocation);
            if (!enabled.getAsBoolean() || result == null || !result.isGranted()) {
                return result;
            }
            return enforce(authentication.get(), wanted, all, result);
        };
    }

    private AuthorizationResult enforce(
            Authentication authentication, List<String> wanted, boolean all, AuthorizationResult granted) {
        if (!(authentication instanceof MepAuthenticationToken token)) {
            // Kiểu xác thực lạ không mang cờ MFA: thất bại theo hướng đóng với quyền cần MFA.
            boolean needsMfa = all
                    ? wanted.stream().anyMatch(catalog.get()::requiresMfa)
                    : wanted.stream().allMatch(catalog.get()::requiresMfa);
            return needsMfa ? new AuthorizationDecision(false) : granted;
        }
        Object principal = token.getPrincipal();
        if (principal instanceof SystemActor) {
            return granted;
        }
        // Quyền đang giữ trong số các quyền biểu thức này chấp nhận.
        List<String> held = token.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(wanted::contains)
                .toList();
        // hasAuthority/hasAnyAuthority: một quyền đang giữ mà không cần MFA là đủ qua; hasAllAuthorities: một quyền cần
        // MFA là phải có MFA.
        MfaPermissionCatalog mfaCatalog = catalog.get();
        boolean needsMfa = all
                ? held.stream().anyMatch(mfaCatalog::requiresMfa)
                : held.stream().allMatch(mfaCatalog::requiresMfa);
        if (!needsMfa) {
            return granted;
        }
        if (principal instanceof ServiceClient) {
            return new AuthorizationDecision(false);
        }
        if (token.mfaSatisfied()) {
            return granted;
        }
        throw new MfaRequiredException();
    }
}
