package vn.mep.hr.internal.calendar;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Thiết lập chấm công và lương, ánh xạ {@code hr.payroll_setting}: một dòng mỗi tenant, chưa có dòng thì {@link Content#DEFAULT}. */
@Entity
@Table(schema = "hr", name = "payroll_setting")
@AuditTrail
public class PayrollSetting extends TenantEntity {

    /**
     * Nội dung thiết lập.
     *
     * @param restDays            ngày nghỉ hằng tuần
     * @param hoursPerDay         giờ chuẩn của một ngày công
     * @param standardDaysMode    cách lấy công chuẩn
     * @param fixedStandardDays   công chuẩn cố định, chỉ có khi {@code FIXED}
     * @param reducedAccidentRate được đóng quỹ tai nạn lao động theo tỷ lệ giảm
     * @param extendedOvertime    áp giới hạn làm thêm năm ở mức cao
     */
    public record Content(
            Set<DayOfWeek> restDays,
            BigDecimal hoursPerDay,
            StandardDaysMode standardDaysMode,
            @Nullable BigDecimal fixedStandardDays,
            boolean reducedAccidentRate,
            boolean extendedOvertime) {

        /** Nghỉ Chủ nhật, 8 giờ, công chuẩn theo lịch. */
        static final Content DEFAULT = new Content(
                Set.of(DayOfWeek.SUNDAY), BigDecimal.valueOf(8), StandardDaysMode.CALENDAR, null, false, false);
    }

    @Column(name = "weekly_rest_days", nullable = false, length = 7)
    private String weeklyRestDays;

    @Column(name = "hours_per_day", nullable = false, precision = 19, scale = 4)
    private BigDecimal hoursPerDay;

    @Enumerated(EnumType.STRING)
    @Column(name = "standard_days_mode", nullable = false)
    private StandardDaysMode standardDaysMode;

    @Column(name = "fixed_standard_days", precision = 19, scale = 4)
    private @Nullable BigDecimal fixedStandardDays;

    @Column(name = "reduced_accident_rate", nullable = false)
    private boolean reducedAccidentRate;

    @Column(name = "extended_overtime", nullable = false)
    private boolean extendedOvertime;

    /** Dành cho JPA. */
    protected PayrollSetting() {
        this.weeklyRestDays = "";
        this.hoursPerDay = BigDecimal.ZERO;
        this.standardDaysMode = StandardDaysMode.CALENDAR;
    }

    PayrollSetting(Content content) {
        this();
        change(content);
    }

    final void change(Content content) {
        StringBuilder days = new StringBuilder();
        for (DayOfWeek day : DayOfWeek.values()) {
            if (content.restDays().contains(day)) {
                days.append(day.getValue());
            }
        }
        this.weeklyRestDays = days.toString();
        this.hoursPerDay = Amounts.quantity(content.hoursPerDay());
        this.standardDaysMode = content.standardDaysMode();
        BigDecimal fixed = content.fixedStandardDays();
        this.fixedStandardDays = fixed == null ? null : Amounts.quantity(fixed);
        this.reducedAccidentRate = content.reducedAccidentRate();
        this.extendedOvertime = content.extendedOvertime();
    }

    public Content content() {
        Set<DayOfWeek> restDays = EnumSet.noneOf(DayOfWeek.class);
        weeklyRestDays.chars().forEach(c -> restDays.add(DayOfWeek.of(c - '0')));
        return new Content(
                restDays, hoursPerDay, standardDaysMode, fixedStandardDays, reducedAccidentRate, extendedOvertime);
    }
}
