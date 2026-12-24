package vn.mep.hr.internal.contract;

/** Cách trả lương. */
public enum WageType {
    /** Lương thời gian. */
    TIME,

    /** Chỉ tiền khoán; ngày lễ, ngày phép trả theo lương hợp đồng. */
    PIECEWORK,

    /** Lương thời gian cộng tiền khoán. */
    MIXED
}
