package vn.mep.platform.kernel;

import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một quyền được cấp cho người dùng (mục 10.1): mã quyền dạng {@code <module>.<chức năng>:<hành động>}
 * (ví dụ {@code sales.order:approve}) cùng phạm vi dữ liệu của lần cấp đó.
 *
 * @param permission mã quyền, không rỗng
 * @param orgUnitId  đơn vị tổ chức (pháp nhân, kho, phân xưởng) mà quyền có hiệu lực; {@code null} là toàn tenant
 */
public record PermissionGrant(String permission, @Nullable UUID orgUnitId) {

    public PermissionGrant {
        Objects.requireNonNull(permission, "permission");
        if (permission.isBlank()) {
            throw new IllegalArgumentException("Mã quyền không được rỗng");
        }
    }
}
