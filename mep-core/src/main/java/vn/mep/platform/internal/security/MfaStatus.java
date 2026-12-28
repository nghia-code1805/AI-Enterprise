package vn.mep.platform.internal.security;

import java.util.List;
import java.util.function.BooleanSupplier;
import vn.mep.contracts.security.MfaResponse;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Quyền nào của người đang gọi cần đăng nhập hai lớp, và lần xác thực hiện tại còn hiệu lực tới lúc nào (ADR 0023), để giao diện
 * mời xác thực trước khi mở màn hình thay vì sau khi người dùng đã nhập xong. Chỉ để hiển thị: lõi vẫn kiểm ở mỗi lần gọi.
 */
public final class MfaStatus {

    private final MfaPermissionCatalog catalog;
    private final BooleanSupplier enabled;

    MfaStatus(MfaPermissionCatalog catalog, BooleanSupplier enabled) {
        this.catalog = catalog;
        this.enabled = enabled;
    }

    /** Đăng nhập hai lớp đang bật; chỉ profile {@code dev} tắt được. */
    public boolean enabled() {
        return enabled.getAsBoolean();
    }

    /** Quyền này đòi đăng nhập hai lớp. */
    public boolean requiresMfa(String permission) {
        return catalog.requiresMfa(permission);
    }

    /** Tắt hai lớp (chỉ dev) thì danh sách quyền rỗng: không màn hình nào phải hỏi. */
    public MfaResponse of(CurrentUser user, MepAuthenticationToken token) {
        if (!enabled.getAsBoolean()) {
            return new MfaResponse(List.of(), null);
        }
        List<String> permissions = user.grants().stream()
                .map(PermissionGrant::permission)
                .distinct()
                .filter(catalog::requiresMfa)
                .sorted()
                .toList();
        return new MfaResponse(permissions, token.mfaValidUntil());
    }
}
