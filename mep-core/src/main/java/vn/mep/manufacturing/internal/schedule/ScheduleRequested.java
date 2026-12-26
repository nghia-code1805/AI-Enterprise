package vn.mep.manufacturing.internal.schedule;

import java.util.UUID;

/** Nội dung sự kiện {@value #EVENT_TYPE}: core-api yêu cầu, {@link ScheduleRequestedHandler} ở core-worker xếp. Chỉ dùng trong module này. */
record ScheduleRequested(UUID scheduleRunId) {

    static final String EVENT_TYPE = "mfg.ScheduleRequested";
}
