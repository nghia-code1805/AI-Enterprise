package vn.mep.hr.internal.timesheet;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Điều cần kiểm trên bảng công, không chặn trình hay duyệt.
 *
 * @param actual số thực tế: giờ làm thêm, hoặc số ngày làm việc không có dòng
 * @param limit  giới hạn giờ của luật; 0 với {@code MISSING_DAYS}
 */
public record TimesheetCheck(Kind kind, UUID employeeId, BigDecimal actual, BigDecimal limit) {

    /** Loại vấn đề. */
    public enum Kind {
        /** Ngày làm việc của nhân viên không có trên bảng công nào: sẽ không được trả lương. */
        MISSING_DAYS,
        /** Vượt giờ làm thêm của tháng. */
        OVERTIME_MONTH,
        /** Vượt giờ làm thêm của năm. */
        OVERTIME_YEAR
    }
}
