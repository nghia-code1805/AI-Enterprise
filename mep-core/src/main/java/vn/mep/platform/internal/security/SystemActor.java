package vn.mep.platform.internal.security;

import java.util.Objects;
import java.util.Set;

/**
 * Principal của phần việc do worker tự chạy (job theo lịch, handler outbox): không có người dùng đăng nhập, quyền do
 * chính job hay handler khai báo (ADR 0017). Nhờ có principal này, {@code @PreAuthorize("hasAuthority(...)")} ở service
 * dùng chung vẫn chạy y như khi gọi từ request: thiếu quyền khai báo thì bị từ chối, không có đường tắt cho worker.
 * <p>
 * Khác {@link ServiceClient} (token của client dịch vụ bên ngoài): không đến từ token nào, chỉ do {@code WorkerScope}
 * dựng. {@code CurrentUser.current()} vẫn rỗng với principal này; người dùng của transaction là
 * {@code TenantContext.SYSTEM_USER_ID}.
 *
 * @param name        tên người thực hiện, dạng {@code job:<tên job>} hoặc {@code outbox:<tên handler>}; ghi vào nhật ký
 *                    và log, nên chỉ chứa tên, không chứa dữ liệu
 * @param permissions các quyền mà job hay handler này khai báo, ví dụ {@code accounting.posting:execute}
 */
public record SystemActor(String name, Set<String> permissions) {

    public SystemActor {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Tên SystemActor không được để trống");
        }
        permissions = Set.copyOf(permissions);
    }
}
