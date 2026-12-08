package vn.mep.platform.internal.approval;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của quản lý luồng duyệt (nhóm {@code PLT}, ADR 0022). Danh mục đầy đủ ở {@code docs/api/ma-loi.md};
 * {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum ApprovalErrorCode implements ErrorCode {

    /** Tên luồng đã có cho loại chứng từ này. */
    FLOW_NAME_TAKEN("MEP-PLT-APPROVAL-FLOW-NAME-TAKEN", 409, "Tên luồng duyệt đã được dùng cho loại chứng từ này"),

    /** Một cấp duyệt trỏ tới vai trò không có trong doanh nghiệp. */
    FLOW_ROLE_UNKNOWN("MEP-PLT-APPROVAL-FLOW-ROLE-UNKNOWN", 422, "Vai trò của cấp duyệt không có trong doanh nghiệp");

    private final String code;
    private final int httpStatus;
    private final String title;

    ApprovalErrorCode(String code, int httpStatus, String title) {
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
