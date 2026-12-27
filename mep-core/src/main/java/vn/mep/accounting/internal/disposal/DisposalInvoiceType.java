package vn.mep.accounting.internal.disposal;

/** Loại hóa đơn gắn vào chứng từ ghi giảm; tên trùng loại chứng từ nguồn trên sổ cái. */
public enum DisposalInvoiceType {
    /** Hóa đơn bán tài sản (thu nhập khác, 711). */
    SALES_INVOICE("711"),
    /** Hóa đơn mua dịch vụ thanh lý (chi phí khác, 811). */
    SUPPLIER_INVOICE("811");

    private final String account;

    DisposalInvoiceType(String account) {
        this.account = account;
    }

    /** Tài khoản phải có trên bút toán của hóa đơn. */
    String account() {
        return account;
    }
}
