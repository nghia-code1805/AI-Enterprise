package vn.mep.accounting.internal.opening;

/** Năm phần dòng của chứng từ số dư đầu kỳ, mỗi phần một mẫu tệp nhập (ADR 0045). */
public enum OpeningSection {
    /** Số dư tài khoản loại 1–4. */
    ACCOUNT,
    /** Công nợ 131/331 theo hóa đơn còn mở. */
    OPEN_ITEM,
    /** Thẻ TSCĐ. */
    FIXED_ASSET,
    /** Thẻ chi phí chờ phân bổ (242). */
    DEFERRED_EXPENSE,
    /** Chi phí dở dang theo lệnh sản xuất (154). */
    WORK_IN_PROGRESS
}
