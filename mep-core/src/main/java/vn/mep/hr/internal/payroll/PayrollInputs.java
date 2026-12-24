package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.WageRegionCode;
import vn.mep.hr.internal.contract.TaxMethod;
import vn.mep.hr.internal.contract.WageType;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.hr.internal.paycomponent.PayRule;

/** Đầu vào của {@link PayrollCalculator}. */
final class PayrollInputs {

    private PayrollInputs() {}

    /**
     * Phần chung của cả bảng lương.
     *
     * @param standardDays công chuẩn dùng để chia lương
     * @param calendarDays số ngày làm việc của tháng theo lịch, tính cả ngày lễ; dùng để đếm ngày không hưởng lương
     * @param rules        khoản lương hiệu lực, khoản được gọi đứng trước ({@code FormulaGraph.ordered})
     */
    record Setup(
            YearMonth month,
            BigDecimal standardDays,
            BigDecimal calendarDays,
            BigDecimal hoursPerDay,
            List<PayRule> rules,
            PayrollParams params) {}

    /**
     * Điều khoản hợp đồng trong một đoạn của tháng.
     *
     * @param allowances số tiền trên hợp đồng theo mã khoản lương
     */
    record Terms(
            LocalDate from,
            LocalDate to,
            WageType wageType,
            BigDecimal wage,
            TaxMethod taxMethod,
            boolean socialInsurance,
            boolean healthInsurance,
            boolean unemploymentInsurance,
            Map<String, BigDecimal> allowances) {

        boolean covers(LocalDate date) {
            return !date.isBefore(from) && !date.isAfter(to);
        }
    }

    /** Một dòng của bảng công đã duyệt. */
    record Day(
            LocalDate date,
            DayType dayType,
            BigDecimal workHours,
            BigDecimal nightHours,
            BigDecimal overtimeDayHours,
            BigDecimal overtimeNightHours,
            @Nullable LeaveType leaveType,
            BigDecimal leaveDays) {}

    /** Tiền khoán của người đó cho một lệnh ở một phân xưởng; âm khi phiếu báo tháng trước bị đảo trong tháng này. */
    record Piecework(UUID orgUnitId, UUID productionOrderId, BigDecimal amount) {}

    /**
     * Một người trong tháng.
     *
     * @param terms               các đoạn hợp đồng của tháng theo thứ tự ngày, không chồng nhau
     * @param monthlyInputs       số nhập tay theo mã khoản lương, kể cả {@code ADJUSTMENT}
     * @param overtimeHoursBefore giờ làm thêm từ đầu năm tới hết tháng trước
     * @param contribute          nhân sự đổi việc đóng bảo hiểm của tháng; trống thì theo số ngày không hưởng lương
     * @param advance             tạm ứng đã chi, trừ vào tháng này
     */
    record Person(
            @Nullable LocalDate hireDate,
            @Nullable WageRegionCode region,
            List<Terms> terms,
            List<Day> days,
            List<Piecework> piecework,
            Map<String, BigDecimal> monthlyInputs,
            int dependents,
            BigDecimal overtimeHoursBefore,
            @Nullable Boolean contribute,
            BigDecimal advance) {}
}
