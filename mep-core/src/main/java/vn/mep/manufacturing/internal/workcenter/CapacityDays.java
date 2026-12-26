package vn.mep.manufacturing.internal.workcenter;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.Amounts;

/**
 * Chốt giờ kế hoạch của các ngày đã qua (TK-83). Mọi lần đổi năng lực gọi {@link #closePast} trước khi đổi: đêm qua việc theo lịch chưa
 * chạy thì ngày hôm qua vẫn được chốt theo số cũ. Người gọi giữ khóa {@link CapacityService#LOCK}.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class CapacityDays {

    /** Trung tâm bị bỏ quên lâu thì chốt dần, mỗi lần gọi một đoạn. */
    static final int MAX_DAYS = 366;

    private static final BigDecimal MINUTES_PER_HOUR = BigDecimal.valueOf(60);

    private final CapacityDayRepository closed;
    private final WorkCenterRepository workCenters;
    private final CenterCalendars calendars;
    private final Clock clock;

    CapacityDays(
            CapacityDayRepository closed, WorkCenterRepository workCenters, CenterCalendars calendars, Clock clock) {
        this.closed = closed;
        this.workCenters = workCenters;
        this.calendars = calendars;
        this.clock = clock;
    }

    LocalDate yesterday() {
        return LocalDate.now(clock).minusDays(1);
    }

    /** Chốt mọi ngày còn thiếu tới hôm qua. */
    void closePast(WorkCenterCapacity capacity) {
        int count;
        do {
            count = closeSome(capacity);
        } while (count == MAX_DAYS);
    }

    /** Chốt tối đa {@link #MAX_DAYS} ngày còn thiếu, từ ngày cũ nhất; trả số ngày đã chốt. */
    int closeSome(WorkCenterCapacity capacity) {
        LocalDate first = closed.lastClosed(capacity.getWorkCenterId())
                .map(day -> day.plusDays(1))
                .orElse(capacity.getSince());
        LocalDate last = first.plusDays(MAX_DAYS - 1L);
        if (last.isAfter(yesterday())) {
            last = yesterday();
        }
        if (first.isAfter(last)) {
            return 0;
        }
        CenterCalendar calendar = calendars.of(capacity, first, last);
        boolean inUse = inUse(capacity);
        List<CapacityDay> days = new ArrayList<>();
        for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
            days.add(new CapacityDay(capacity.getWorkCenterId(), date, planned(capacity, calendar, date, inUse)));
        }
        closed.saveAllAndFlush(days);
        return days.size();
    }

    /** Tính lại một ngày đã chốt sau khi ngày riêng của nó đổi; ngày chưa chốt thì không làm gì. */
    void recalculate(WorkCenterCapacity capacity, LocalDate date) {
        closed.findByWorkCenterIdAndWorkDate(capacity.getWorkCenterId(), date).ifPresent(day -> {
            day.change(planned(capacity, calendars.of(capacity, date, date), date, inUse(capacity)));
            closed.saveAndFlush(day);
        });
    }

    /** Trung tâm ngừng dùng thì không có giờ kế hoạch. */
    private static BigDecimal planned(
            WorkCenterCapacity capacity, CenterCalendar calendar, LocalDate date, boolean inUse) {
        long minutes =
                inUse ? (long) calendar.openMinutes(date) * capacity.values().machineCount() : 0;
        return Amounts.divide(BigDecimal.valueOf(minutes), MINUTES_PER_HOUR, Amounts.QUANTITY_SCALE);
    }

    private boolean inUse(WorkCenterCapacity capacity) {
        return workCenters
                .findById(capacity.getWorkCenterId())
                .map(center -> center.getStatus() == WorkCenterStatus.ACTIVE)
                .orElse(false);
    }
}
