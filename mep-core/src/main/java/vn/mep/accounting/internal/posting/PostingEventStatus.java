package vn.mep.accounting.internal.posting;

/** Trạng thái một sự kiện trong hàng đợi của bộ hạch toán ({@code acc.posting_event}, ADR 0033). */
public enum PostingEventStatus {
    /** Đã ghi bút toán. Trạng thái cuối. */
    POSTED,
    /** Hạch toán lỗi; kế toán sửa nguyên nhân rồi hạch toán lại, hoặc bỏ qua. */
    ERROR,
    /** Kế toán bỏ qua có lý do: nghiệp vụ không vào sổ. Trạng thái cuối. */
    IGNORED
}
