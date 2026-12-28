package vn.mep.platform.internal.iam;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của quản lý người dùng, vai trò và giao vai trò (nhóm {@code PLT}, ADR 0020). Danh mục đầy đủ ở
 * {@code docs/api/ma-loi.md}; {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum AccessErrorCode implements ErrorCode {

    /** Lần giao vai trò (hoặc đổi quyền của vai trò) làm một người giữ cả hai phía của cặp việc cần tách nhiệm (mục 10.3). */
    DUTY_CONFLICT(
            "MEP-PLT-DUTY-CONFLICT", 422, "Giao quyền này làm một người giữ cả hai phía của cặp việc cần tách nhiệm"),

    /** Gửi kèm ngoại lệ tách nhiệm nhưng người gọi không có quyền xác nhận (hoặc thiếu lý do). */
    DUTY_EXCEPTION_FORBIDDEN("MEP-PLT-DUTY-EXCEPTION-FORBIDDEN", 403, "Không có quyền xác nhận ngoại lệ tách nhiệm"),

    /** Mã quyền gửi lên không có trong danh mục {@code plt.permission}. */
    UNKNOWN_PERMISSION("MEP-PLT-UNKNOWN-PERMISSION", 422, "Mã quyền không có trong danh mục"),

    /** Không xóa được vai trò còn đang giao cho người dùng. */
    ROLE_IN_USE("MEP-PLT-ROLE-IN-USE", 409, "Vai trò đang được giao cho người dùng"),

    /** Tên vai trò đã có trong doanh nghiệp. */
    ROLE_NAME_TAKEN("MEP-PLT-ROLE-NAME-TAKEN", 409, "Tên vai trò đã được dùng"),

    /** Người dùng đã được giao vai trò này ở cùng phạm vi. */
    ROLE_ALREADY_ASSIGNED("MEP-PLT-ROLE-ALREADY-ASSIGNED", 409, "Người dùng đã được giao vai trò này ở phạm vi này"),

    /** Tài khoản đã có hồ sơ người dùng ở doanh nghiệp. */
    USER_ALREADY_REGISTERED("MEP-PLT-USER-ALREADY-REGISTERED", 409, "Người dùng đã có hồ sơ"),

    /** Đơn vị tổ chức làm phạm vi của lần giao vai trò không có trong doanh nghiệp, hoặc đã ngừng dùng (ADR 0028). */
    ORG_UNIT_NOT_FOUND("MEP-PLT-ORG-UNIT-NOT-FOUND", 422, "Đơn vị tổ chức của phạm vi không có hoặc đã ngừng dùng"),

    /** Người dùng giữ quyền cần đăng nhập hai lớp nhưng token của request chưa thỏa (ADR 0023, RFC 9470). */
    MFA_REQUIRED("MEP-PLT-MFA-REQUIRED", 401, "Cần xác thực hai lớp cho thao tác này"),

    /** Người dùng không được tự vô hiệu hóa tài khoản của mình (tránh tự khóa mình ngoài hệ thống). */
    SELF_DISABLE("MEP-PLT-SELF-DISABLE", 422, "Không thể tự vô hiệu hóa tài khoản của mình"),

    /** Tự giao vai trò cho mình, hoặc thêm quyền vào vai trò mình đang giữ, khi còn quản trị viên khác. */
    SELF_GRANT("MEP-PLT-SELF-GRANT", 422, "Không tự nâng quyền cho mình được"),

    /** Thay đổi làm doanh nghiệp không còn người quản trị nào đang hoạt động. */
    LAST_ADMIN("MEP-PLT-LAST-ADMIN", 422, "Doanh nghiệp phải còn ít nhất một người quản trị");

    private final String code;
    private final int httpStatus;
    private final String title;

    AccessErrorCode(String code, int httpStatus, String title) {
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
