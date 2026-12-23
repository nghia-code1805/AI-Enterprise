package vn.mep.sales.internal.returns;

/** Loại chứng từ giảm trừ doanh thu của một hóa đơn đã phát hành. */
public enum SalesReturnKind {
    /** Khách trả lại hàng: có số lượng, hàng về kho bằng phiếu nhập. */
    RETURN,
    /** Giảm giá sau bán: chỉ có số tiền, không có hàng về. */
    ALLOWANCE
}
