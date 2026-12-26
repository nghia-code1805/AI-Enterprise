package vn.mep.finance.internal.bank;

import java.util.List;

/** Chiều của giao dịch trên sao kê: tiền vào hay tiền ra khỏi tài khoản ngân hàng của doanh nghiệp. */
public enum BankDirection {
    /** Tiền vào tài khoản: khớp với phiếu thu, hoặc phiếu chi đảo khi ngân hàng trả lại tiền. */
    IN(List.of(BankMatchDocType.RECEIPT, BankMatchDocType.PAYMENT_REVERSAL)),
    /** Tiền ra khỏi tài khoản: khớp với phiếu chi, cả lệnh chuyển tiền khi ngân hàng ghi nợ một lần, hoặc phiếu thu đảo. */
    OUT(List.of(BankMatchDocType.PAYMENT, BankMatchDocType.TRANSFER_ORDER, BankMatchDocType.RECEIPT_REVERSAL));

    private final List<BankMatchDocType> docTypes;

    BankDirection(List<BankMatchDocType> docTypes) {
        this.docTypes = docTypes;
    }

    /** Loại chứng từ khớp được với dòng chiều này; loại đứng trước được ưu tiên khi nhiều loại cùng thỏa. */
    public List<BankMatchDocType> docTypes() {
        return docTypes;
    }
}
