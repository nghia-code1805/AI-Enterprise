package vn.mep.purchasing.internal.order;

/** Đơn mua đã nhận hàng tới đâu; hàng không đạt cũng tính là đã nhận. */
public enum ReceiptProgress {
    NONE,
    PARTIAL,
    FULL
}
