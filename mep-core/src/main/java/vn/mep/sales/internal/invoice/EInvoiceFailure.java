package vn.mep.sales.internal.invoice;

/** Vì sao hóa đơn điện tử phát hành lỗi: hai loại xử lý khác nhau (ADR 0049, 0069). */
public enum EInvoiceFailure {
    /** Hệ thống ngoài từ chối dứt khoát: sửa rồi gửi lại, hoặc hủy. */
    REJECTED,
    /** Chưa gửi tới nơi, có thể đã phát hành mà lõi chưa biết: chỉ gửi lại, không hủy và không lập hóa đơn khác. */
    UNDELIVERED
}
