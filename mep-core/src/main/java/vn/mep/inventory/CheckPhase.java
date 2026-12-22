package vn.mep.inventory;

/** Lúc {@link StockMoveSource#check} được gọi. */
public enum CheckPhase {
    /** Trình phiếu: kiểm sớm để người lập biết lỗi. */
    SUBMIT,
    /** Mỗi lần duyệt (kể cả cấp cuối, trước khi ghi sổ tồn): kiểm lại số còn lại và tách nhiệm. */
    APPROVE
}
