package vn.mep.purchasing.internal.receipt;

/** Bước còn thiếu của một lần nhận hàng (thiết kế bổ sung lát 2 mục 5). */
public enum ReceiptLineState {
    /** Đã giảm công nợ nhiều hơn số đã trả: chờ xuất trả hàng. */
    AWAITING_RETURN,
    /** Giữ lại nhiều hơn số phải trả tiền: chờ hóa đơn. */
    AWAITING_INVOICE,
    /** Giữ lại ít hơn số phải trả tiền: chờ hóa đơn điều chỉnh. */
    AWAITING_CREDIT_NOTE
}
