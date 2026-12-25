package vn.mep.hr;

/** Khoản phải trả người lao động mà một phiếu chi trả được (ADR 0059). */
public enum PayableKind {
    /** Đợt chi lương của một bảng lương đã ghi sổ. */
    SALARY,
    /** Tạm ứng lương đã duyệt. */
    SALARY_ADVANCE
}
