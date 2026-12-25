package vn.mep.finance.internal.bank;

import java.util.List;

/** Chiều của giao dịch trên sao kê: tiền vào hay tiền ra khỏi tài khoản ngân hàng của doanh nghiệp. */
public enum BankDirection {
    /** Tiền vào tài khoản: khớp với phiếu thu. */
    IN(List.of(BankMatchDocType.RECEIPT)),
    /** Tiền ra khỏi tài khoản: khớp với phiếu chi, hoặc cả lệnh chuyển tiền khi ngân hàng ghi nợ một lần. */
    OUT(List.of(BankMatchDocType.PAYMENT, BankMatchDocType.TRANSFER_ORDER));

    private final List<BankMatchDocType> docTypes;

    BankDirection(List<BankMatchDocType> docTypes) {
        this.docTypes = docTypes;
    }

    /** Loại chứng từ khớp được với dòng chiều này; loại đứng trước được ưu tiên khi cả hai cùng thỏa. */
    public List<BankMatchDocType> docTypes() {
        return docTypes;
    }
}
