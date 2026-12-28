package vn.mep.contracts.security;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Đăng nhập hai lớp của người đang gọi (trong {@code GET /api/me}).
 *
 * @param permissions quyền đang giữ mà mỗi lần dùng cần đăng nhập hai lớp, sắp theo bảng chữ cái
 * @param validUntil  lần xác thực hai lớp hiện tại hết hiệu lực lúc nào; {@code null} khi chưa xác thực hoặc đã hết hiệu lực
 * @param acrValues   mức xác thực phải xin ở {@code acr_values} khi đăng nhập lại; giống giá trị trong lỗi step-up
 */
public record MfaResponse(
        List<String> permissions, @Nullable Instant validUntil, String acrValues) {}
