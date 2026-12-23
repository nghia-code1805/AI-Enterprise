package vn.mep.hr.internal;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của module Nhân sự (nhóm {@code MEP-HR-*}, ADR 0014). Mỗi mã có một dòng ở {@code docs/api/ma-loi.md}
 * ({@code ErrorCodeCatalogTest} chặn lệch) và một dòng ở {@code ERROR_POLICY} của giao diện.
 */
public enum HrErrorCode implements ErrorCode {
    /** Nhân viên sai dạng hoặc đơn vị không dùng được. */
    EMPLOYEE_INVALID("MEP-HR-EMPLOYEE-INVALID", 422, "Nhân viên không hợp lệ"),

    /** Mã nhân viên đã có (không phân biệt hoa thường). */
    EMPLOYEE_CODE_TAKEN("MEP-HR-EMPLOYEE-CODE-TAKEN", 409, "Mã nhân viên đã có");

    private final String code;
    private final int httpStatus;
    private final String title;

    HrErrorCode(String code, int httpStatus, String title) {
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
