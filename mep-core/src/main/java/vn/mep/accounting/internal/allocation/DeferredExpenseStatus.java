package vn.mep.accounting.internal.allocation;

/** Trạng thái thẻ chi phí chờ phân bổ. */
public enum DeferredExpenseStatus {
    /** Đang phân bổ: vào bảng phân bổ. */
    ACTIVE,
    /** Đã kết thúc sớm bằng chứng từ ghi giảm (ADR 0070). */
    ENDED
}
