/**
 * <b>Nhân sự – Tiền lương</b> – schema PostgreSQL {@code hr}, làm ở GĐ 4; nhân viên tối thiểu làm sớm từ GĐ 3 (ADR 0054).
 * <p>
 * Hồ sơ, hợp đồng, ca, chấm công, nghỉ phép, tăng ca, lương thời gian và lương sản phẩm, bảo hiểm, thuế TNCN.
 * <p>
 * Chứng từ chính: hợp đồng, bảng công, bảng lương.<br>
 * Bảng dữ liệu cốt lõi: {@code employee, contract, dependent, timesheet, leave_request, pay_period, pay_component, payslip, payslip_line}.<br>
 * Gói con (trong {@code internal}): personnel, timekeeping, payroll.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Nhân sự – Tiền lương",
        allowedDependencies = {"platform", "platform :: kernel", "masterdata"})
@NullMarked
package vn.mep.hr;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
