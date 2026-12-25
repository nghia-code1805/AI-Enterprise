package vn.mep.platform.internal.persistence;

/** Role database của một pool bỏ qua được Row-Level Security: lỗi cấu hình, khác với không nối được database. */
final class RoleBypassesRlsException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    RoleBypassesRlsException(String message) {
        super(message);
    }
}
