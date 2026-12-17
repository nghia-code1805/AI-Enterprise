package vn.mep.finance.internal.bank;

/** Loại chứng từ một dòng sao kê khớp tới; mỗi loại ứng với một bảng của {@code fin}. */
public enum BankMatchDocType {
    RECEIPT("fin.receipt"),
    PAYMENT("fin.payment");

    private final String table;

    BankMatchDocType(String table) {
        this.table = table;
    }

    /** Tên bảng đầy đủ schema (hằng của mã, không bao giờ từ request, nên ghép vào câu SQL được). */
    String table() {
        return table;
    }
}
