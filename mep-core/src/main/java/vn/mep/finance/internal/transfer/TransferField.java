package vn.mep.finance.internal.transfer;

/** Nội dung của một cột trong tệp chuyển tiền. */
public enum TransferField {
    STT,
    ACCOUNT_NO,
    ACCOUNT_HOLDER,
    BANK_NAME,
    /** Mã ngân hàng nhận theo bảng mã của ngân hàng chuyển. */
    BANK_CODE,
    AMOUNT,
    CONTENT
}
