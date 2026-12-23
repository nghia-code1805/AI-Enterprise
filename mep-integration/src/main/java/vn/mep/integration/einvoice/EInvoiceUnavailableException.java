package vn.mep.integration.einvoice;

/** Nhà cung cấp hóa đơn điện tử tạm thời không dùng được, hoặc không biết chắc kết quả; gọi lại sau với cùng khóa. */
public class EInvoiceUnavailableException extends RuntimeException {

    public EInvoiceUnavailableException(String message) {
        super(message);
    }

    public EInvoiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
