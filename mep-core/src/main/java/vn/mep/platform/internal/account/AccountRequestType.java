package vn.mep.platform.internal.account;

/** Loại yêu cầu tài khoản ({@code plt.account_request.request_type}). */
public enum AccountRequestType {

    /** Tạo tài khoản mới ở Keycloak rồi hồ sơ ở lõi. */
    CREATE_USER,

    /** Khóa tài khoản ở Keycloak; hồ sơ ở lõi đã được đặt {@code DISABLED} ngay lúc gửi. */
    DISABLE_USER,

    /** Mở lại tài khoản đã khóa của một người dùng; hồ sơ hoạt động lại ngay lúc gửi, đăng nhập được khi bên vận hành mở xong. */
    ENABLE_USER
}
