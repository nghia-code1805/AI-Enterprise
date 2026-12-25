package vn.mep.hr.internal.payroll;

import java.util.UUID;

/**
 * Nội dung sự kiện {@value #EVENT_TYPE}: core-api yêu cầu, {@link PayrollCalculationHandler} ở core-worker tính. Chỉ dùng trong module này.
 *
 * @param requestNo số thứ tự yêu cầu; đã có yêu cầu mới hơn thì bỏ qua
 */
record PayrollCalculationRequested(UUID payrollId, int requestNo) {

    static final String EVENT_TYPE = "hr.PayrollCalculationRequested";
}
