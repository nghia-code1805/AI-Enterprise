package vn.mep.platform.internal.security;

import java.util.Collection;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Kết quả xác thực của lõi, luôn ở trạng thái đã xác thực: principal là {@link CurrentUser} (người dùng),
 * {@link ServiceClient} (client dịch vụ) hoặc {@link SystemActor} (phần việc worker tự chạy, ADR 0017); authorities là
 * các mã quyền ({@code sales.order:approve}) để {@code @PreAuthorize("hasAuthority(...)")} kiểm ở tầng service.
 * <p>
 * Constructor công khai để test dựng được security context mà không qua JWT (xem {@code @WithMepUser}) và để
 * {@code WorkerScope} dựng danh tính hệ thống.
 */
public final class MepAuthenticationToken extends AbstractAuthenticationToken {

    private static final long serialVersionUID = 1L;

    private final Object principal;

    public MepAuthenticationToken(CurrentUser user) {
        super(authorities(user.grants().stream().map(PermissionGrant::permission)));
        this.principal = user;
        setAuthenticated(true);
    }

    public MepAuthenticationToken(ServiceClient client) {
        super(authorities(client.permissions().stream()));
        this.principal = client;
        setAuthenticated(true);
    }

    public MepAuthenticationToken(SystemActor actor) {
        super(authorities(actor.permissions().stream()));
        this.principal = actor;
        setAuthenticated(true);
    }

    private static Collection<GrantedAuthority> authorities(Stream<String> permissions) {
        return permissions.<GrantedAuthority>map(SimpleGrantedAuthority::new).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Object getPrincipal() {
        return principal;
    }

    /** Token đã được kiểm chứng ở decoder; không giữ lại chuỗi token trong đối tượng xác thực. */
    @Override
    public Object getCredentials() {
        return "";
    }

    /** {@code sub} với người dùng, {@code azp} với client dịch vụ, {@code system:<tên>} với phần việc của worker. */
    @Override
    public String getName() {
        if (principal instanceof CurrentUser user) {
            return user.userId().toString();
        }
        if (principal instanceof SystemActor actor) {
            return "system:" + actor.name();
        }
        return ((ServiceClient) principal).clientId();
    }
}
