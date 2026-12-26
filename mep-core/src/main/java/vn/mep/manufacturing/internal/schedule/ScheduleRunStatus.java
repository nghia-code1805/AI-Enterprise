package vn.mep.manufacturing.internal.schedule;

/** Trạng thái một lần xếp lịch. {@code FAILED} là lần chạy quá lâu không xong, đã bị lần yêu cầu sau thay. */
public enum ScheduleRunStatus {
    REQUESTED,
    DONE,
    FAILED
}
