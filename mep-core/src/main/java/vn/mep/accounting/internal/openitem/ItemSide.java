package vn.mep.accounting.internal.openitem;

/** Bên của dòng sổ cái sinh ra khoản mở. Khớp luôn nối một bên với bên kia. */
public enum ItemSide {
    DEBIT,
    CREDIT;

    ItemSide opposite() {
        return this == DEBIT ? CREDIT : DEBIT;
    }
}
