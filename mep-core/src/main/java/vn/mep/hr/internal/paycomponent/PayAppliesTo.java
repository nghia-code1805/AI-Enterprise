package vn.mep.hr.internal.paycomponent;

/** Ai có khoản lương này. */
public enum PayAppliesTo {
    /** Mọi người trên bảng lương. */
    ALL,
    /** Người có khoản này trên hợp đồng; {@code AMOUNT} là số trên hợp đồng. */
    CONTRACT,
    /** Người được nhập số trong tháng; {@code AMOUNT} là số nhập. */
    INPUT
}
