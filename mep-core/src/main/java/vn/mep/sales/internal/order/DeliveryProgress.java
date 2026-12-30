package vn.mep.sales.internal.order;

/** Đơn bán đã giao hàng tới đâu. */
public enum DeliveryProgress {
    NONE,
    PARTIAL,
    FULL;

    static DeliveryProgress of(boolean anyDelivered, boolean anyOpen) {
        if (!anyDelivered) {
            return NONE;
        }
        return anyOpen ? PARTIAL : FULL;
    }
}
