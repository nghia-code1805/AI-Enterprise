package vn.mep.contracts.integration;

/** Loại việc tích hợp mà lõi gửi sang gateway (ADR 0049). */
public final class IntegrationJobTypes {

    /** Phát hành một hóa đơn GTGT điện tử; nội dung là {@link EInvoiceIssueRequest}, kết quả là {@link EInvoiceIssued}. */
    public static final String EINVOICE_ISSUE = "EINVOICE_ISSUE";

    /**
     * Phát hành một hóa đơn điều chỉnh giảm cho hóa đơn đã phát hành; nội dung là {@link EInvoiceAdjustRequest}, kết quả là
     * {@link EInvoiceIssued} của hóa đơn điều chỉnh.
     */
    public static final String EINVOICE_ADJUST = "EINVOICE_ADJUST";

    /**
     * Phát hành một hóa đơn thay thế cho hóa đơn đã phát hành có sai sót; nội dung là {@link EInvoiceReplaceRequest}, kết quả là
     * {@link EInvoiceIssued} của hóa đơn mới.
     */
    public static final String EINVOICE_REPLACE = "EINVOICE_REPLACE";

    /**
     * Lấy sao kê của một tài khoản ngân hàng; nội dung là {@link BankStatementFetchRequest}, kết quả là {@link BankStatementFetched}. Việc
     * chỉ đọc nên hỏi lại bao nhiêu lần cũng không gây hại.
     */
    public static final String BANK_STATEMENT_FETCH = "BANK_STATEMENT_FETCH";

    private IntegrationJobTypes() {}
}
