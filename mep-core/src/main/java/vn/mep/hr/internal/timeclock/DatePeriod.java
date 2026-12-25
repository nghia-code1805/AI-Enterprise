package vn.mep.hr.internal.timeclock;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/** Khoảng ngày có thể chưa đóng; thuần Java. */
record DatePeriod(LocalDate from, @Nullable LocalDate to) {

    boolean ordered() {
        return to == null || !to.isBefore(from);
    }

    boolean overlaps(DatePeriod other) {
        return (to == null || !to.isBefore(other.from)) && (other.to == null || !other.to.isBefore(from));
    }
}
