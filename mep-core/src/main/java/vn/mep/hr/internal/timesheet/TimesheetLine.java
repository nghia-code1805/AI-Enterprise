package vn.mep.hr.internal.timesheet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng của {@link Timesheet}, ánh xạ {@code hr.timesheet_line}: một nhân viên trong một ngày. Chỉ đổi qua {@link Timesheet#change}. */
@Entity
@Table(schema = "hr", name = "timesheet_line")
@AuditTrail
public class TimesheetLine extends TenantEntity implements DocumentLine {

    /** Khóa của dòng trong bảng công. */
    record Key(UUID employeeId, LocalDate workDate) {}

    /**
     * Giờ và ngày nghỉ của một dòng.
     *
     * @param workHours          giờ thường; ngày nghỉ hằng tuần và ngày lễ là 0
     * @param nightHours         phần giờ thường làm ban đêm
     * @param overtimeDayHours   giờ làm thêm ban ngày
     * @param overtimeNightHours giờ làm thêm ban đêm
     * @param leaveDays          phần ngày nghỉ, từ 0 đến 1
     */
    public record Content(
            UUID employeeId,
            LocalDate workDate,
            @Nullable UUID shiftId,
            BigDecimal workHours,
            BigDecimal nightHours,
            BigDecimal overtimeDayHours,
            BigDecimal overtimeNightHours,
            @Nullable LeaveType leaveType,
            BigDecimal leaveDays) {

        Key key() {
            return new Key(employeeId, workDate);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "timesheet_id", nullable = false, updatable = false)
    private Timesheet timesheet;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "work_date", nullable = false, updatable = false)
    private LocalDate workDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "day_type", nullable = false)
    private DayType dayType = DayType.NORMAL;

    @Column(name = "shift_id")
    private @Nullable UUID shiftId;

    @Column(name = "work_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal workHours = BigDecimal.ZERO;

    @Column(name = "night_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal nightHours = BigDecimal.ZERO;

    @Column(name = "overtime_day_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal overtimeDayHours = BigDecimal.ZERO;

    @Column(name = "overtime_night_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal overtimeNightHours = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type")
    private @Nullable LeaveType leaveType;

    @Column(name = "leave_days", nullable = false, precision = 19, scale = 4)
    private BigDecimal leaveDays = BigDecimal.ZERO;

    /** Dành cho JPA. */
    protected TimesheetLine() {
        this.employeeId = new UUID(0L, 0L);
        this.workDate = LocalDate.EPOCH;
    }

    TimesheetLine(Timesheet timesheet, Content content, DayType dayType) {
        this();
        this.timesheet = Objects.requireNonNull(timesheet, "timesheet");
        this.employeeId = content.employeeId();
        this.workDate = content.workDate();
        change(content, dayType);
    }

    final void change(Content content, DayType newDayType) {
        this.dayType = newDayType;
        this.shiftId = content.shiftId();
        this.workHours = Amounts.quantity(content.workHours());
        this.nightHours = Amounts.quantity(content.nightHours());
        this.overtimeDayHours = Amounts.quantity(content.overtimeDayHours());
        this.overtimeNightHours = Amounts.quantity(content.overtimeNightHours());
        this.leaveType = content.leaveType();
        this.leaveDays = Amounts.quantity(content.leaveDays());
    }

    @Override
    public String documentType() {
        return Timesheet.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return timesheet.requireId();
    }

    public Content content() {
        return new Content(
                employeeId,
                workDate,
                shiftId,
                workHours,
                nightHours,
                overtimeDayHours,
                overtimeNightHours,
                leaveType,
                leaveDays);
    }

    /** Loại ngày theo lịch lúc lưu; tỷ lệ làm thêm lấy theo đây. */
    public DayType getDayType() {
        return dayType;
    }

    Key key() {
        return new Key(employeeId, workDate);
    }

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("employeeId", employeeId);
        content.put("workDate", workDate);
        content.put("dayType", dayType);
        content.put("shiftId", shiftId);
        content.put("workHours", workHours);
        content.put("nightHours", nightHours);
        content.put("overtimeDayHours", overtimeDayHours);
        content.put("overtimeNightHours", overtimeNightHours);
        content.put("leaveType", leaveType);
        content.put("leaveDays", leaveDays);
        return content;
    }
}
