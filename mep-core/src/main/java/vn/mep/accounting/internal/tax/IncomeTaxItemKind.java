package vn.mep.accounting.internal.tax;

/** Loại dòng kế toán nhập trên chứng từ thuế thu nhập doanh nghiệp (ADR 0071). */
public enum IncomeTaxItemKind {
    /** Điều chỉnh tăng thu nhập, ví dụ chi phí không được trừ. */
    INCREASE,
    /** Điều chỉnh giảm thu nhập. */
    DECREASE,
    /** Thu nhập miễn thuế. */
    EXEMPT,
    /** Lỗ của một năm trước được chuyển. */
    LOSS
}
