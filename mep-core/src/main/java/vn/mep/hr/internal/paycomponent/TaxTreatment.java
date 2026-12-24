package vn.mep.hr.internal.paycomponent;

/** Cách tính thuế TNCN của một khoản thu nhập. */
public enum TaxTreatment {
    TAXABLE,
    EXEMPT,
    /** Miễn tới một mức mỗi tháng, phần vượt chịu thuế. */
    EXEMPT_UP_TO
}
