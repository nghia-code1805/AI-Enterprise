package vn.mep.platform.internal.security;

import java.time.Instant;
import java.util.Collection;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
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
    private final boolean mfaSatisfied;
    private final @Nullable Instant mfaValidUntil;

    /**
     * Người dùng dựng bằng code (test, dev): coi như đã qua đăng nhập hai lớp, vì không có token để kiểm {@code acr}.
     * Đường JWT dùng constructor có cờ ở dưới, tính cờ từ chính token của request.
     */
    public MepAuthenticationToken(CurrentUser user) {
        this(user, true);
    }

    /**
     * @param mfaSatisfied token của request đã qua đăng nhập hai lớp (ADR 0023): {@code acr} đạt mức và {@code auth_time} còn
     *                     trong {@code max-age}; tính ở mỗi request, không bao giờ nằm trong cache quyền
     */
    public MepAuthenticationToken(CurrentUser user, boolean mfaSatisfied) {
        this(user, mfaSatisfied, null);
    }

    /** @param mfaValidUntil lần xác thực hai lớp này hết hiệu lực lúc nào, chỉ để báo cho giao diện; null khi không có */
    MepAuthenticationToken(CurrentUser user, boolean mfaSatisfied, @Nullable Instant mfaValidUntil) {
        super(authorities(user.grants().stream().map(PermissionGrant::permission)));
        this.principal = user;
        this.mfaSatisfied = mfaSatisfied;
        this.mfaValidUntil = mfaValidUntil;
        setAuthenticated(true);
    }

    public MepAuthenticationToken(ServiceClient client) {
        super(authorities(client.permissions().stream()));
        this.principal = client;
        this.mfaSatisfied = false;
        this.mfaValidUntil = null;
        setAuthenticated(true);
    }

    public MepAuthenticationToken(SystemActor actor) {
        super(authorities(actor.permissions().stream()));
        this.principal = actor;
        this.mfaSatisfied = false;
        this.mfaValidUntil = null;
        setAuthenticated(true);
    }

    private static Collection<GrantedAuthority> authorities(Stream<String> permissions) {
        return permissions.<GrantedAuthority>map(SimpleGrantedAuthority::new).collect(Collectors.toUnmodifiableSet());
    }

    /** Token của request này đã qua đăng nhập hai lớp (chỉ có nghĩa với người dùng; client dịch vụ và worker luôn {@code false}). */
    public boolean mfaSatisfied() {
        return mfaSatisfied;
    }

    /** Lần xác thực hai lớp của token hết hiệu lực lúc nào; null khi token chưa qua hai lớp hoặc hai lớp đang tắt. */
    public @Nullable Instant mfaValidUntil() {
        return mfaValidUntil;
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
