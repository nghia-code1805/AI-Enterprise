package vn.mep.platform.internal.security.web;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.contracts.security.GrantResponse;
import vn.mep.contracts.security.MeResponse;
import vn.mep.contracts.security.MfaResponse;
import vn.mep.contracts.security.PrincipalKind;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.MfaStatus;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.internal.tenant.TenantInfo;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * {@code GET /api/me}: danh tính và quyền của chủ thể đang gọi, để giao diện hiện đúng tên và đúng chức năng.
 * <p>
 * Chỉ phản chiếu principal mà filter bảo mật đã dựng từ JWT đã kiểm chứng: không có tham số nào (kể cả tenant), và
 * quyền hiển thị ở đây không thay cho việc kiểm quyền ở tầng service ở mỗi lần gọi. Chỉ cần đăng nhập, không đòi quyền
 * riêng (xem {@code SecurityConfiguration}).
 */
@RestController
@Profile("api")
@RequestMapping("/api/me")
public class MeController {

    private final TenantInfo tenantInfo;
    private final MfaStatus mfaStatus;

    MeController(TenantInfo tenantInfo, MfaStatus mfaStatus) {
        this.tenantInfo = tenantInfo;
        this.mfaStatus = mfaStatus;
    }

    /** Thứ tự ổn định cho {@code grants}: theo mã quyền, rồi toàn tenant ({@code null}) trước đơn vị cụ thể. */
    private static final Comparator<PermissionGrant> GRANT_ORDER = Comparator.comparing(PermissionGrant::permission)
            .thenComparing(PermissionGrant::orgUnitId, Comparator.nullsFirst(Comparator.<UUID>naturalOrder()));

    @GetMapping
    public MeResponse me(Authentication authentication) {
        Object principal = authentication.getPrincipal();
        if (principal instanceof CurrentUser user && authentication instanceof MepAuthenticationToken token) {
            return forUser(user, tenantInfo.currentName(), mfaStatus.of(user, token));
        }
        if (principal instanceof ServiceClient client) {
            return forServiceClient(client);
        }
        throw new IllegalStateException("Principal không phải người dùng hay client dịch vụ của lõi: " + principal);
    }

    private static MeResponse forUser(CurrentUser user, @Nullable String tenantName, MfaResponse mfa) {
        List<String> permissions = user.grants().stream()
                .map(PermissionGrant::permission)
                .distinct()
                .sorted()
                .toList();
        List<GrantResponse> grants = user.grants().stream()
                .sorted(GRANT_ORDER)
                .map(grant -> new GrantResponse(grant.permission(), grant.orgUnitId()))
                .toList();
        return new MeResponse(
                PrincipalKind.USER,
                user.username(),
                user.userId(),
                user.tenantId(),
                tenantName,
                user.displayName(),
                permissions,
                grants,
                mfa);
    }

    private static MeResponse forServiceClient(ServiceClient client) {
        return new MeResponse(
                PrincipalKind.SERVICE,
                client.clientId(),
                null,
                null,
                null,
                null,
                client.permissions().stream().sorted().toList(),
                List.of(),
                null);
    }
}
