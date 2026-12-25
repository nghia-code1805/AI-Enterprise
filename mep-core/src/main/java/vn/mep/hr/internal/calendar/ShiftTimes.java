package vn.mep.hr.internal.calendar;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Khung giờ của một ca như phép suy ra công cần biết (ADR 0062); thuần Java.
 *
 * @param lengthMinutes từ giờ vào đến giờ ra, kể cả nghỉ giữa ca
 * @param breakStart    trống khi ca không khai giờ nghỉ
 */
public record ShiftTimes(
        UUID id,
        String code,
        LocalTime startTime,
        int lengthMinutes,
        int breakMinutes,
        @Nullable LocalTime breakStart,
        BigDecimal standardHours,
        BigDecimal nightHours) {

    private static final int DAY = 24 * 60;

    /** Giờ vào của ca bắt đầu ở {@code date}. */
    public LocalDateTime startOn(LocalDate date) {
        return date.atTime(startTime);
    }

    /** Giờ ra của ca bắt đầu ở {@code date}; ca đêm thì sang ngày hôm sau. */
    public LocalDateTime endOn(LocalDate date) {
        return startOn(date).plusMinutes(lengthMinutes);
    }

    /** Giờ vào, tính bằng phút kể từ 0 giờ của ngày bắt đầu ca. */
    public int startMinute() {
        return startTime.toSecondOfDay() / 60;
    }

    /** Giờ ra, tính như {@link #startMinute}; ca đêm thì lớn hơn 1440. */
    public int endMinute() {
        return startMinute() + lengthMinutes;
    }

    /** Lúc bắt đầu nghỉ, tính như {@link #startMinute}; ca không khai thì là giờ ra. */
    public int breakStartMinute() {
        return breakStart == null ? endMinute() : startMinute() + offset(startTime, breakStart);
    }

    /** Số phút từ {@code start} tới {@code time}, {@code time} trước {@code start} là của ngày hôm sau. */
    static int offset(LocalTime start, LocalTime time) {
        return Math.floorMod((int) Duration.between(start, time).toMinutes(), DAY);
    }
}
