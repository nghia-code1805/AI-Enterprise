package vn.mep.manufacturing.internal.mrp;

import java.util.UUID;

/** Nội dung sự kiện {@value #EVENT_TYPE}: core-api yêu cầu, {@link MrpRequestedHandler} ở core-worker tính. Chỉ dùng trong module này. */
record MrpRequested(UUID mrpRunId) {

    static final String EVENT_TYPE = "mfg.MrpRequested";
}
