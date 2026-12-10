package vn.mep.platform.internal.account;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của yêu cầu tài khoản (nhóm {@code PLT}, ADR 0024). Danh mục đầy đủ ở {@code docs/api/ma-loi.md};
 * {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum AccountRequestErrorCode implements ErrorCode {

    /** Đã có yêu cầu đang mở cho cùng tên đăng nhập (tạo) hoặc cùng người dùng (khóa). */
    ACCOUNT_REQUEST_DUPLICATE(
            "MEP-PLT-ACCOUNT-REQUEST-DUPLICATE", 409, "Đã có yêu cầu đang xử lý cho tên đăng nhập hoặc người dùng này"),

    /** Doanh nghiệp đang có quá nhiều yêu cầu chờ xử lý (chống làm ngập hàng đợi của bên vận hành). */
    ACCOUNT_REQUEST_LIMIT("MEP-PLT-ACCOUNT-REQUEST-LIMIT", 422, "Quá nhiều yêu cầu tài khoản đang chờ xử lý"),

    /** Yêu cầu không ở trạng thái cho phép thao tác (đã có người nhận, đã xong, đã bị từ chối). */
    ACCOUNT_REQUEST_INVALID_STATE(
            "MEP-PLT-ACCOUNT-REQUEST-INVALID-STATE", 409, "Yêu cầu không ở trạng thái cho phép thao tác này"),

    /** Bên vận hành báo xong với {@code keycloakSub} đã là hồ sơ người dùng của doanh nghiệp khác. */
    ACCOUNT_REQUEST_ACCOUNT_TAKEN(
            "MEP-PLT-ACCOUNT-REQUEST-ACCOUNT-TAKEN", 409, "Tài khoản đã thuộc về doanh nghiệp khác");

    private final String code;
    private final int httpStatus;
    private final String title;

    AccountRequestErrorCode(String code, int httpStatus, String title) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.title = title;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }

    @Override
    public String title() {
        return title;
    }
}
