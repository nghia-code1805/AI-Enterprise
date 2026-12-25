package vn.mep.finance.internal.bank;

/** Dòng sao kê được khớp bằng cách nào. */
public enum BankMatchMethod {
    /** Hệ thống tự khớp vì có dấu hiệu chắc chắn ({@link BankAutoMatchService}). */
    AUTO,
    /** Người dùng khớp. */
    MANUAL
}
