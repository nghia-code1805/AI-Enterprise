package vn.mep.platform.internal.account;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một yêu cầu còn mở trong hàng đợi của bên vận hành (mọi tenant, ADR 0024). Mang tên đăng nhập, email và tên hiển thị vì bên vận
 * hành cần chúng để tạo tài khoản ở Keycloak: dữ liệu cá nhân của tenant, ngoại lệ có chủ ý của quy tắc "chỉ trả id" (ADR 0016).
 */
public record OpenAccountRequest(
        UUID id,
        UUID tenantId,
        AccountRequestType requestType,
        @Nullable String username,
        @Nullable String email,
        @Nullable String displayName,
        @Nullable UUID userId,
        AccountRequestStatus status,
        Instant createdAt) {}
