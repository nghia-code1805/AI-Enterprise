package vn.mep.integration.bank;

/** Ngân hàng tạm thời không trả lời; hỏi lại sau. */
public class BankUnavailableException extends RuntimeException {

    public BankUnavailableException(String message) {
        super(message);
    }

    public BankUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
