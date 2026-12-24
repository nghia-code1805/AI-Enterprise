package vn.mep.hr.internal.paycomponent;

/** Khoản lương cộng vào thu nhập, trừ vào thực nhận, hay do doanh nghiệp chịu. */
public enum PayComponentKind {
    /** Thu nhập của người lao động. */
    EARNING,
    /** Trừ vào thực nhận, sau thuế. */
    DEDUCTION,
    /** Chi phí của doanh nghiệp, người lao động không nhận. */
    EMPLOYER_COST
}
