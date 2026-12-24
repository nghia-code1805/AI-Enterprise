package vn.mep.accounting.internal.gl;

/** Nguồn của một bút toán trong sổ cái (cột {@code source_type}, ADR 0032). */
public enum LedgerSource {

    /** Phiếu kế toán người lập, đã duyệt (kể cả phiếu đảo). */
    MANUAL,

    /** Sự kiện của module nghiệp vụ qua bộ hạch toán (ADR 0003); mang {@code source_event_id}. */
    EVENT,

    /** Chứng từ số dư đầu kỳ (mục 11.2). */
    OPENING,

    /** Bút toán kết chuyển cuối kỳ (ACC-CLOSE…). */
    CLOSING,

    /** Bút toán giá thành của một tháng (MFG-CLOSE, ADR 0052), ngày cuối tháng. */
    COSTING,

    /** Chênh lệch giá thành của hàng đã rời kho sau cuối tháng, ngày duyệt chứng từ giá thành (thiết kế GĐ 3 mục 9.5). */
    COSTING_LATE
}
