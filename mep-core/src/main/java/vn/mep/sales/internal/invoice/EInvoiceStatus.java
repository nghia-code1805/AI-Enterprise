package vn.mep.sales.internal.invoice;

/** Trạng thái phát hành hóa đơn điện tử của một hóa đơn bán đã duyệt (ADR 0049). */
public enum EInvoiceStatus {
    /** Đã gửi, chờ phát hành. Gateway hoặc nhà cung cấp chậm hay lỗi tạm thời thì vẫn ở đây. */
    PENDING_ISSUE,
    /** Đã phát hành, có số hóa đơn điện tử. */
    ISSUED,
    /** Bị từ chối hoặc không gửi được: người dùng xem lỗi rồi gửi lại. */
    FAILED
}
