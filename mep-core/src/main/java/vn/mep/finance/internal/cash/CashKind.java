package vn.mep.finance.internal.cash;

/** Loại quỹ: tiền mặt (TK 111x) hoặc tài khoản ngân hàng (TK 112x); không đổi sau khi tạo. */
public enum CashKind {
    CASH("111"),
    BANK("112");

    private final String ledgerPrefix;

    CashKind(String ledgerPrefix) {
        this.ledgerPrefix = ledgerPrefix;
    }

    /** Số hiệu sổ cái của quỹ loại này phải bắt đầu bằng chuỗi này (Phụ lục II TT99: 111 tiền mặt, 112 tiền gửi ngân hàng). */
    public String ledgerPrefix() {
        return ledgerPrefix;
    }
}
