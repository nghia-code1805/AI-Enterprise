package vn.mep.contracts.security;

/** Loại chủ thể đang gọi API: người dùng đăng nhập hay client dịch vụ (token không có tenant). */
public enum PrincipalKind {

    /** Người dùng đăng nhập của một tenant. */
    USER,

    /** Client dịch vụ (ví dụ {@code mep-integration}): không có người dùng, không có tenant. */
    SERVICE
}
