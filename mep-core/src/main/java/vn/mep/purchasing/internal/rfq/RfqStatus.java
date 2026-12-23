package vn.mep.purchasing.internal.rfq;

/** Trạng thái yêu cầu báo giá. */
public enum RfqStatus {
    /** Đang hỏi giá: sửa và ghi giá được. */
    OPEN,
    /** Đã chọn nhà cung cấp. */
    CLOSED,
    /** Đã hủy. */
    CANCELLED
}
