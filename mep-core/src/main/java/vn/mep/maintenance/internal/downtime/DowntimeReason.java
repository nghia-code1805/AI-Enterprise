package vn.mep.maintenance.internal.downtime;

/** Lý do dừng máy. {@link #MAINTENANCE} và {@link #NO_ORDER} là dừng có kế hoạch, không trừ vào khả dụng (TK-60, TK-95). */
public enum DowntimeReason {
    /** Máy hỏng. */
    BREAKDOWN,
    /** Đổi khuôn, chỉnh máy. */
    SETUP,
    /** Thiếu vật tư. */
    NO_MATERIAL,
    /** Thiếu người. */
    NO_OPERATOR,
    /** Không có việc để làm. */
    NO_ORDER,
    /** Lý do khác, bắt buộc ghi chú. */
    OTHER,
    /** Bảo trì có kế hoạch. */
    MAINTENANCE
}
