package vn.mep.platform.internal.security;

/**
 * Từ chối khởi động khi đăng nhập hai lớp bị tắt ngoài profile {@code dev} (ADR 0023, mục 5): tắt nhầm ở production làm
 * mọi quyền cần MFA (duyệt chi, khóa kỳ, quản trị người dùng…) mở cho phiên chỉ có mật khẩu mà không báo lỗi.
 */
final class MfaStartupGuard {

    MfaStartupGuard(boolean mfaEnabled, boolean devProfile) {
        if (!mfaEnabled && !devProfile) {
            throw new IllegalStateException(
                    "mep.security.mfa.enabled=false chỉ được dùng ở profile dev: ở môi trường thật đăng nhập hai lớp bắt buộc (ADR 0023).");
        }
    }
}
