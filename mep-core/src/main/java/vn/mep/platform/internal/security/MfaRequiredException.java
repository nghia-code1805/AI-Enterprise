package vn.mep.platform.internal.security;

import org.springframework.security.core.AuthenticationException;

/**
 * Người dùng giữ quyền cần đăng nhập hai lớp nhưng token của request chưa thỏa (ADR 0023, RFC 9470): {@code acr} chưa
 * đạt mức hoặc {@code auth_time} đã quá {@code max-age}. Là {@link AuthenticationException} để thoát qua
 * {@code ExceptionTranslationFilter} tới {@code ProblemAuthenticationEntryPoint}, nơi dựng 401 step-up; không phải
 * {@code AccessDeniedException} vì người dùng không thiếu quyền, chỉ thiếu bằng chứng xác thực.
 * <p>
 * Thông điệp không nêu mã quyền: người không giữ quyền nhận 403 như cũ, nên chỉ người giữ quyền mới thấy lỗi này.
 */
final class MfaRequiredException extends AuthenticationException {

    private static final long serialVersionUID = 1L;

    MfaRequiredException() {
        super("Step-up authentication required");
    }
}
