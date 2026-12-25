package vn.mep.finance.internal.bank;

/** Loại chứng từ một dòng sao kê khớp tới; mỗi loại ứng với một bảng của {@code fin}. */
public enum BankMatchDocType {
    RECEIPT("fin.receipt", "phiếu thu", "false", "d.bank_ref"),
    PAYMENT("fin.payment", "phiếu chi", "(d.kind in ('SALARY', 'SALARY_ADVANCE'))", "cast(null as varchar)");

    private final String table;
    private final String label;
    private final String sharedSql;
    private final String bankRefSql;

    BankMatchDocType(String table, String label, String sharedSql, String bankRefSql) {
        this.table = table;
        this.label = label;
        this.sharedSql = sharedSql;
        this.bankRefSql = bankRefSql;
    }

    /** Tên bảng đầy đủ schema (hằng của mã, không bao giờ từ request, nên ghép vào câu SQL được). */
    String table() {
        return table;
    }

    /** Tên hiển thị, chữ thường. */
    String label() {
        return label;
    }

    /** Biểu thức SQL (bí danh {@code d}): nhiều dòng sao kê cùng khớp được một chứng từ loại này hay không. */
    String sharedSql() {
        return sharedSql;
    }

    /** Biểu thức SQL (bí danh {@code d}): số tham chiếu ngân hàng ghi trên chứng từ. */
    String bankRefSql() {
        return bankRefSql;
    }
}
