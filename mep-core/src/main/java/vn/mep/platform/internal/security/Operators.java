package vn.mep.platform.internal.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Cửa kiểm "người gọi là bên vận hành SaaS" cho các phương thức {@code operator.*} (ADR 0021, ADR 0027). Các mã
 * {@code operator.*} không có trong {@code plt.permission} nên người dùng của tenant không giữ được; nhưng token của người
 * dùng vẫn có thể mang chuỗi quyền đó nếu ai đó cấu hình sai, nên mỗi phương thức vận hành gọi hàm này thêm một lần như lớp
 * phòng thủ thứ hai (không nằm trong {@code @PreAuthorize}).
 */
public final class Operators {

    private Operators() {}

    /**
     * Tên client dịch vụ đang gọi ({@code azp} của token).
     *
     * @throws AccessDeniedException khi principal không phải {@link ServiceClient} (người dùng của tenant, hoặc chưa đăng nhập)
     */
    public static String requireOperator() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof ServiceClient client) {
            return client.clientId();
        }
        throw new AccessDeniedException("Chỉ client dịch vụ của bên vận hành được dùng chức năng này");
    }
}
