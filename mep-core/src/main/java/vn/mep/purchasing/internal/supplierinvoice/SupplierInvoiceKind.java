package vn.mep.purchasing.internal.supplierinvoice;

/** Loại hóa đơn mua vào (thiết kế GĐ 2 mục 5.3), đặt lúc lập và không đổi. */
public enum SupplierInvoiceKind {
    /** Hàng hóa nhập kho theo đơn mua: đối chiếu 3 chiều (PUR-INV). */
    GOODS,
    /** Dịch vụ: không qua kho, ghi thẳng chi phí (PUR-SVC). */
    SERVICE,
    /** Tài sản cố định: mỗi dòng một thẻ (FA-ACQ). */
    ASSET
}
