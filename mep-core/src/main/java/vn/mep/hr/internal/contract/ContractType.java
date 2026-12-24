package vn.mep.hr.internal.contract;

/** Loại hợp đồng. */
public enum ContractType {
    /** Hợp đồng lao động không xác định thời hạn. */
    INDEFINITE,

    /** Hợp đồng lao động xác định thời hạn. */
    FIXED_TERM,

    /** Hợp đồng thử việc riêng. */
    PROBATION,

    /** Không phải hợp đồng lao động (khoán việc, dịch vụ). */
    SERVICE
}
