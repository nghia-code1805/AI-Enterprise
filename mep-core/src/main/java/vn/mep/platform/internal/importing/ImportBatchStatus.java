package vn.mep.platform.internal.importing;

/** Trạng thái lô nhập (ADR 0030); chỉ đi từ {@code STAGED} sang một trong hai trạng thái cuối. */
public enum ImportBatchStatus {

    /** Đã nạp vào vùng tạm, chưa đụng dữ liệu thật; còn xem lỗi, ghi hoặc hủy được. */
    STAGED,

    /** Đã ghi chính thức. */
    COMMITTED,

    /** Đã hủy trước khi ghi; nạp lại cùng tệp được. */
    CANCELLED
}
