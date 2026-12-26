package vn.mep.sales.internal.invoice;

/** Loại hóa đơn bán, không đổi sau khi lập (ADR 0069). */
public enum InvoiceKind {

    /** Bán hàng: mỗi dòng một lần giao, hạch toán vào 511 (SAL-INV). */
    GOODS,

    /** Thu nhập khác, ví dụ bán máy cũ: dòng ghi tay, hạch toán vào 711 (SAL-OTH); không đụng kho, đơn bán, giá vốn. */
    OTHER_INCOME
}
