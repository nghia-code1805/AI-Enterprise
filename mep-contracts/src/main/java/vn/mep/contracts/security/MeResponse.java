package vn.mep.contracts.security;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Danh tính và quyền của chủ thể đang gọi, trả về ở {@code GET /api/me}. Giao diện dùng để biết đang đăng nhập là ai
 * và hiện chức năng nào; quyền thật vẫn do lõi kiểm ở tầng service ở mỗi lần gọi, nên đây chỉ để hiển thị.
 *
 * @param kind        người dùng hay client dịch vụ
 * @param name        tên đăng nhập ({@code preferred_username}) với người dùng, {@code azp} với client dịch vụ
 * @param userId      {@code sub} của người dùng; {@code null} với client dịch vụ
 * @param tenantId    tenant của người dùng; {@code null} với client dịch vụ
 * @param tenantName  tên doanh nghiệp (từ {@code plt.tenant}); {@code null} với client dịch vụ
 * @param displayName tên hiển thị của người dùng; {@code null} với client dịch vụ
 * @param permissions mã quyền, sắp theo bảng chữ cái, không trùng (gộp mọi phạm vi đơn vị)
 * @param grants      từng lần cấp quyền kèm phạm vi đơn vị; rỗng với client dịch vụ
 * @param mfa         đăng nhập hai lớp; {@code null} với client dịch vụ
 */
public record MeResponse(
        PrincipalKind kind,
        String name,
        @Nullable UUID userId,
        @Nullable UUID tenantId,
        @Nullable String tenantName,
        @Nullable String displayName,
        List<String> permissions,
        List<GrantResponse> grants,
        @Nullable MfaResponse mfa) {}
