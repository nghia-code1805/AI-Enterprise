package vn.mep.reporting.internal.support;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Khoảng ngày của một báo cáo, bao gồm cả hai đầu, tối đa {@value #MAX_MONTHS} tháng. */
public record ReportPeriod(LocalDate from, LocalDate to) {

    static final int MAX_MONTHS = 24;

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** @throws BusinessException {@code MEP-API-VALIDATION} khi ngày cuối đứng trước ngày đầu hoặc khoảng quá dài */
    public static ReportPeriod of(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw invalid("không được trước ngày đầu");
        }
        if (!to.isBefore(from.plusMonths(MAX_MONTHS))) {
            throw invalid("phải nằm trong " + MAX_MONTHS + " tháng kể từ ngày đầu");
        }
        return new ReportPeriod(from, to);
    }

    /**
     * Các tháng tròn từ tháng chứa {@code fromMonth} đến hết tháng chứa {@code toMonth}.
     *
     * @throws BusinessException {@code MEP-API-VALIDATION} như {@link #of}
     */
    public static ReportPeriod ofMonths(LocalDate fromMonth, LocalDate toMonth) {
        YearMonth last = YearMonth.from(toMonth);
        return of(fromMonth.withDayOfMonth(1), last.atEndOfMonth());
    }

    /** Số tháng của khoảng gồm các tháng tròn. */
    public int months() {
        return (int) ChronoUnit.MONTHS.between(YearMonth.from(from), YearMonth.from(to)) + 1;
    }

    /** Số ngày, tính cả hai đầu. */
    public long days() {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    /** Thời điểm bắt đầu ngày đầu, theo giờ Việt Nam. */
    public OffsetDateTime start() {
        return from.atStartOfDay(ZONE).toOffsetDateTime();
    }

    /** Thời điểm hết ngày cuối, không thuộc khoảng. */
    public OffsetDateTime end() {
        return to.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
    }

    public String label() {
        return "Từ " + DAY.format(from) + " đến " + DAY.format(to);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION, "Khoảng ngày không hợp lệ.", List.of(new FieldViolation("to", message)));
    }
}
