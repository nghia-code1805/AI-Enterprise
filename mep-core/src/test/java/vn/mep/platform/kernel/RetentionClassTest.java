package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/**
 * {@link RetentionClass}: hạn lưu = 31/12 của (năm của ngày chứng từ + số năm lưu), tính theo năm dương lịch (mục 12.1,
 * ADR 0017). Unit test thuần.
 */
class RetentionClassTest {

    @Test
    void tenYearsRunsToTheEndOfTheYearTenYearsLater() {
        assertThat(RetentionClass.R10.retentionUntil(LocalDate.of(2026, 3, 15))).contains(LocalDate.of(2036, 12, 31));
    }

    @Test
    void fiveYearsRunsToTheEndOfTheYearFiveYearsLater() {
        assertThat(RetentionClass.R5.retentionUntil(LocalDate.of(2026, 3, 15))).contains(LocalDate.of(2031, 12, 31));
    }

    /** Ngày chứng từ cuối năm vẫn tính theo năm của nó: không nhảy sang năm sau. */
    @Test
    void lastDayOfTheYearStillCountsFromThatYear() {
        assertThat(RetentionClass.R10.retentionUntil(LocalDate.of(2026, 12, 31)))
                .contains(LocalDate.of(2036, 12, 31));
        assertThat(RetentionClass.R10.retentionUntil(LocalDate.of(2026, 1, 1))).contains(LocalDate.of(2036, 12, 31));
    }

    /** Năm nhuận không làm lệch hạn: luôn rơi vào 31/12. */
    @Test
    void leapDayDocumentStillEndsOnDecember31() {
        assertThat(RetentionClass.R5.retentionUntil(LocalDate.of(2028, 2, 29))).contains(LocalDate.of(2033, 12, 31));
    }

    @Test
    void permanentRetentionHasNoDeadline() {
        assertThat(RetentionClass.PERM.retentionUntil(LocalDate.of(2026, 3, 15)))
                .isEmpty();
    }
}
