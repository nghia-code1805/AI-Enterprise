package vn.mep.maintenance.internal.downtime;

/** Lý do dừng máy. Chỉ {@link #MAINTENANCE} không trừ vào khả dụng (TK-60). */
public enum DowntimeReason {
    /** Máy hỏng. */
    BREAKDOWN,
    /** Đổi khuôn, chỉnh máy. */
    SETUP,
    /** Thiếu vật tư. */
    NO_MATERIAL,
    /** Thiếu người. */
    NO_OPERATOR,
    /** Lý do khác, bắt buộc ghi chú. */
    OTHER,
    /** Bảo trì có kế hoạch. */
    MAINTENANCE
}
