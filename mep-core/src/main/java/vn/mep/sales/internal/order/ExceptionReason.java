package vn.mep.sales.internal.order;

/**
 * Lý do đơn bán đi luồng duyệt ngoại lệ {@code SALES_ORDER_EXCEPTION} (thiết kế GĐ 2 mục 6.3), quyết lúc trình và cố định đến
 * khi trả về nháp.
 */
public enum ExceptionReason {
    /** Mức dùng hạn mức công nợ vượt hạn mức của khách hàng (ADR 0047). */
    CREDIT_LIMIT,
    /** Có dòng chiết khấu vượt mức tối đa của cài đặt bán hàng. */
    DISCOUNT,
    /** Cả hai. */
    CREDIT_LIMIT_AND_DISCOUNT;

    static ExceptionReason of(boolean credit, boolean discount) {
        if (credit && discount) {
            return CREDIT_LIMIT_AND_DISCOUNT;
        }
        return credit ? CREDIT_LIMIT : DISCOUNT;
    }

    boolean coversCredit() {
        return this == CREDIT_LIMIT || this == CREDIT_LIMIT_AND_DISCOUNT;
    }
}
