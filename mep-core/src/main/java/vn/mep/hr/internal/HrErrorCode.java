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
    EMPLOYEE_CODE_TAKEN("MEP-HR-EMPLOYEE-CODE-TAKEN", 409, "Mã nhân viên đã có"),

    /** Dữ liệu cá nhân đã khai: sửa bản đang có thay vì khai lại. */
    PRIVATE_DATA_EXISTS("MEP-HR-PRIVATE-DATA-EXISTS", 409, "Đã có dữ liệu cá nhân"),

    /** Nhân viên đã có một tài khoản nhận lương đang dùng. */
    BANK_ACCOUNT_EXISTS("MEP-HR-BANK-ACCOUNT-EXISTS", 409, "Đã có tài khoản nhận lương"),

    /** Người phụ thuộc sai tháng, thiếu giấy tờ, hoặc đã được giảm trừ ở nơi khác trong cùng tháng. */
    DEPENDENT_INVALID("MEP-HR-DEPENDENT-INVALID", 422, "Người phụ thuộc không hợp lệ"),

    /** Hợp đồng hoặc phụ lục sai điều khoản, sai hợp đồng gốc hoặc trùng ngày hiệu lực. */
    CONTRACT_INVALID("MEP-HR-CONTRACT-INVALID", 422, "Hợp đồng không hợp lệ");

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
