package vn.mep.platform.internal.security;

import java.util.List;
import vn.mep.contracts.security.MfaResponse;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Quyền nào của người đang gọi cần đăng nhập hai lớp, và lần xác thực hiện tại còn hiệu lực tới lúc nào (ADR 0023), để giao diện
 * mời xác thực trước khi mở màn hình thay vì sau khi người dùng đã nhập xong. Chỉ để hiển thị: lõi vẫn kiểm ở mỗi lần gọi.
 */
public final class MfaStatus {

    private final MfaPermissionCatalog catalog;
    private final MepSecurityProperties.Mfa settings;

    MfaStatus(MfaPermissionCatalog catalog, MepSecurityProperties.Mfa settings) {
        this.catalog = catalog;
        this.settings = settings;
    }

    /** Đăng nhập hai lớp đang bật; chỉ profile {@code dev} tắt được. */
    public boolean enabled() {
        return settings.enabled();
    }

    /** Quyền này đòi đăng nhập hai lớp. */
    public boolean requiresMfa(String permission) {
        return catalog.requiresMfa(permission);
    }

    /** Tắt hai lớp (chỉ dev) thì danh sách quyền rỗng: không màn hình nào phải hỏi. */
    public MfaResponse of(CurrentUser user, MepAuthenticationToken token) {
        if (!settings.enabled()) {
            return new MfaResponse(List.of(), null, settings.acr());
        }
        List<String> permissions = user.grants().stream()
                .map(PermissionGrant::permission)
                .distinct()
                .filter(catalog::requiresMfa)
                .sorted()
                .toList();
        return new MfaResponse(permissions, token.mfaValidUntil(), settings.acr());
    }
}
