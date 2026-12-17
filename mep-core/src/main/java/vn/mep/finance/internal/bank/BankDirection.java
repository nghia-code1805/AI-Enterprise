package vn.mep.finance.internal.bank;

/** Chiều của giao dịch trên sao kê: tiền vào hay tiền ra khỏi tài khoản ngân hàng của doanh nghiệp. */
public enum BankDirection {
    /** Tiền vào tài khoản: khớp với phiếu thu. */
    IN(BankMatchDocType.RECEIPT),
    /** Tiền ra khỏi tài khoản: khớp với phiếu chi. */
    OUT(BankMatchDocType.PAYMENT);

    private final BankMatchDocType docType;

    BankDirection(BankMatchDocType docType) {
        this.docType = docType;
    }

    /** Loại chứng từ khớp được với dòng chiều này. */
    public BankMatchDocType docType() {
        return docType;
    }
}
