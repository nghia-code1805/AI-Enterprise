package vn.mep.hr;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Khung giờ của một ca, tính bằng phút kể từ 0 giờ của ngày bắt đầu ca; ca qua nửa đêm thì vượt 1440.
 *
 * @param breakStartMinute lúc bắt đầu nghỉ giữa ca; trống khi ca không nghỉ hoặc chưa khai
 * @param active           ca còn đang dùng
 */
public record WorkShift(
        UUID id,
        String code,
        int startMinute,
        int endMinute,
        @Nullable Integer breakStartMinute,
        int breakMinutes,
        boolean active) {

    /** Số phút làm việc của ca, đã trừ nghỉ giữa ca. */
    public int workMinutes() {
        return endMinute - startMinute - breakMinutes;
    }
}
