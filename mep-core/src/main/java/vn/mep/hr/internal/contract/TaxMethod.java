package vn.mep.hr.internal.contract;

/** Cách khấu trừ thuế TNCN (thiết kế GĐ 4 mục 3). */
public enum TaxMethod {
    /** Biểu lũy tiến từng phần, có giảm trừ gia cảnh. */
    PROGRESSIVE,

    /** Khấu trừ một tỷ lệ cố định trên mỗi lần trả. */
    FLAT,

    /** Như {@link #FLAT} nhưng có cam kết thu nhập thấp nên không khấu trừ. */
    FLAT_COMMITTED,

    /** Cá nhân không cư trú. */
    NON_RESIDENT
}
