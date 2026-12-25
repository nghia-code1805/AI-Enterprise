package vn.mep.reporting.internal.support;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Khoảng ngày của một báo cáo, bao gồm cả hai đầu, tối đa {@value #MAX_MONTHS} tháng. */
public record ReportPeriod(LocalDate from, LocalDate to) {

    static final int MAX_MONTHS = 24;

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

    public String label() {
        return "Từ " + DAY.format(from) + " đến " + DAY.format(to);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION, "Khoảng ngày không hợp lệ.", List.of(new FieldViolation("to", message)));
    }
}
