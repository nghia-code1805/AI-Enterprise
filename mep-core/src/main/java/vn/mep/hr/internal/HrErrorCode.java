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
    CONTRACT_INVALID("MEP-HR-CONTRACT-INVALID", 422, "Hợp đồng không hợp lệ"),

    /** Thiết lập chấm công, ngày lễ, vùng lương hoặc ca sai. */
    SETTING_INVALID("MEP-HR-SETTING-INVALID", 422, "Thiết lập không hợp lệ"),

    /** Mã ca đã có (không phân biệt hoa thường). */
    SHIFT_CODE_TAKEN("MEP-HR-SHIFT-CODE-TAKEN", 409, "Mã ca đã có"),

    /** Đơn nghỉ sai ngày, sai số ngày, trùng đơn khác hoặc trùng bảng công đã duyệt. */
    LEAVE_INVALID("MEP-HR-LEAVE-INVALID", 422, "Đơn nghỉ không hợp lệ"),

    /** Phép năm còn lại không đủ, hoặc chưa khai phép năm. */
    LEAVE_BALANCE_EXCEEDED("MEP-HR-LEAVE-BALANCE-EXCEEDED", 409, "Không đủ phép năm"),

    /** Dòng bảng công sai giờ, sai ngày, thiếu đơn nghỉ, hoặc ngày đã có ở bảng công khác. */
    TIMESHEET_INVALID("MEP-HR-TIMESHEET-INVALID", 422, "Bảng công không hợp lệ"),

    /** Đơn vị đã có bảng công còn hiệu lực của tháng. */
    TIMESHEET_DUPLICATE("MEP-HR-TIMESHEET-DUPLICATE", 409, "Đã có bảng công của tháng"),

    /** Bảng công không đảo được: chưa ghi sổ, là phiếu đảo hoặc đã có phiếu đảo. */
    TIMESHEET_NOT_REVERSIBLE("MEP-HR-TIMESHEET-NOT-REVERSIBLE", 409, "Bảng công không đảo được"),

    /** Máy chấm công, thẻ, phân ca hoặc lượt quẹt sai. */
    TIME_CLOCK_INVALID("MEP-HR-TIME-CLOCK-INVALID", 422, "Dữ liệu chấm công không hợp lệ"),

    /** Mã máy chấm công đã có (không phân biệt hoa thường). */
    TIME_CLOCK_CODE_TAKEN("MEP-HR-TIME-CLOCK-CODE-TAKEN", 409, "Mã máy chấm công đã có"),

    /** Máy gửi lượt quẹt bằng khóa sai, khóa đã thay, hoặc máy đã ngừng dùng. Gateway đổi thành 401 cho máy. */
    TIME_CLOCK_KEY_INVALID("MEP-HR-TIME-CLOCK-KEY-INVALID", 422, "Khóa máy chấm công không đúng"),

    /** PIN ở trạm dễ đoán, trùng PIN đang dùng, đã thu hồi, hoặc cấp cho người đã nghỉ (ADR 0066). */
    PIN_INVALID("MEP-HR-PIN-INVALID", 422, "PIN không hợp lệ"),

    /** Ngày công của lượt quẹt đã nằm trên bảng công đã duyệt. */
    TIME_PUNCH_CLOSED("MEP-HR-TIME-PUNCH-CLOSED", 409, "Ngày công đã duyệt"),

    /** Khoản lương sai mã, công thức hỏng, gọi vòng, thiếu cách tính thuế hoặc tài khoản. */
    PAY_COMPONENT_INVALID("MEP-HR-PAY-COMPONENT-INVALID", 422, "Khoản lương không hợp lệ"),

    /** Mã khoản lương đã có. */
    PAY_COMPONENT_CODE_TAKEN("MEP-HR-PAY-COMPONENT-CODE-TAKEN", 409, "Mã khoản lương đã có"),

    /** Phiên bản khoản lương không ở trạng thái cho phép thao tác. */
    PAY_COMPONENT_INVALID_STATE("MEP-HR-PAY-COMPONENT-INVALID-STATE", 409, "Phiên bản khoản lương không đổi được"),

    /** Bảng lương sai pháp nhân, sai ngày trả, sai số nhập, chưa tính xong hoặc còn lỗi. */
    PAYROLL_INVALID("MEP-HR-PAYROLL-INVALID", 422, "Bảng lương không hợp lệ"),

    /** Pháp nhân đã có bảng lương còn hiệu lực của tháng. */
    PAYROLL_DUPLICATE("MEP-HR-PAYROLL-DUPLICATE", 409, "Đã có bảng lương của tháng"),

    /** Lần tính trước chưa xong. */
    PAYROLL_CALCULATING("MEP-HR-PAYROLL-CALCULATING", 409, "Bảng lương đang được tính"),

    /** Số liệu nguồn đã đổi sau lần tính. */
    PAYROLL_STALE("MEP-HR-PAYROLL-STALE", 409, "Bảng lương không còn khớp số liệu nguồn"),

    /** Tháng lương của người liên quan đã duyệt nên số liệu nguồn không đổi được nữa. */
    PAYROLL_CLOSED("MEP-HR-PAYROLL-CLOSED", 409, "Bảng lương của tháng đã duyệt"),

    /** Bảng lương chưa ghi sổ, là phiếu đảo hoặc đã có phiếu đảo. */
    PAYROLL_NOT_REVERSIBLE("MEP-HR-PAYROLL-NOT-REVERSIBLE", 409, "Không đảo được bảng lương"),

    /** Bảng lương đã có đợt chi, hoặc bảo hiểm, thuế của tháng đã nộp. */
    PAYROLL_PAID("MEP-HR-PAYROLL-PAID", 409, "Bảng lương đã chi"),

    /** Tạm ứng không hợp lệ: pháp nhân, người nhận, số tiền, thiếu tài khoản nhận. */
    ADVANCE_INVALID("MEP-HR-ADVANCE-INVALID", 422, "Tạm ứng lương không hợp lệ"),

    /** Đợt chi không hợp lệ: bảng lương chưa ghi sổ, người đã nằm trong đợt khác hoặc thiếu tài khoản nhận. */
    PAYOUT_INVALID("MEP-HR-PAYOUT-INVALID", 422, "Đợt chi lương không hợp lệ"),

    /** Đợt chi hoặc tạm ứng đã hủy, đã trả hoặc đang được phiếu chi khác giữ. */
    PAYABLE_NOT_OPEN("MEP-HR-PAYABLE-NOT-OPEN", 409, "Khoản phải trả không còn mở"),

    /** Tài khoản nhận lương của ai đó đã đổi, thiếu hoặc ngừng dùng so với lúc lập. */
    PAYEE_CHANGED("MEP-HR-PAYEE-CHANGED", 409, "Tài khoản nhận lương đã đổi"),

    /** Số nộp bảo hiểm hoặc thuế vượt số còn phải nộp của tháng. */
    CONTRIBUTION_EXCEEDS("MEP-HR-CONTRIBUTION-EXCEEDS", 409, "Vượt số còn phải nộp");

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
