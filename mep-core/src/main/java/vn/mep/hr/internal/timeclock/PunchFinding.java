package vn.mep.hr.internal.timeclock;

import org.jspecify.annotations.Nullable;

/**
 * Điều cần người xem ở một ngày công suy ra từ lượt quẹt (thiết kế GĐ 5 lát 3 mục 4.3).
 *
 * @param minutes số phút thật của đi muộn, về sớm, hoặc số phút ngoài chuẩn; trống khi loại không có số
 */
public record PunchFinding(PunchIssue issue, @Nullable Integer minutes) {

    /** Loại vấn đề. */
    public enum PunchIssue {
        /** Chưa phân ca và doanh nghiệp không có ca mặc định. */
        NO_SHIFT,
        /** Ca có nghỉ giữa ca mà chưa khai giờ bắt đầu nghỉ. */
        SHIFT_INCOMPLETE,
        /** Ngày làm việc không có lượt, đơn nghỉ không phủ hết ngày. */
        NO_PUNCH,
        /** Chỉ có một lượt. */
        MISSING_PUNCH,
        /** Có lượt vào, lượt ra nhưng không chạm ca. */
        OUTSIDE_SHIFT,
        LATE,
        EARLY_LEAVE,
        /** Có giờ ngoài chuẩn ở ngày làm việc. */
        OVERSTAY,
        /** Có mặt ngày nghỉ hằng tuần hoặc ngày lễ. */
        WORKED_ON_DAY_OFF,
        /** Có lượt trong ngày nghỉ cả ngày theo đơn. */
        PUNCH_ON_LEAVE
    }
}
