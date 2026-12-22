package vn.mep.inventory;

/** Lúc {@link StockMoveSource#check} được gọi. */
public enum CheckPhase {
    /** Trình phiếu: kiểm sớm để người lập biết lỗi. */
    SUBMIT,
    /** Mỗi lần duyệt (kể cả cấp cuối, trước khi ghi sổ tồn): kiểm lại số còn lại và tách nhiệm. */
    APPROVE,
    /**
     * Mỗi lần duyệt phiếu đảo, trước khi kho khóa dòng tồn: nguồn khóa chứng từ của mình (giữ thứ tự khóa "chứng từ nguồn trước
     * tồn kho", thiết kế GĐ 2 mục 2.5) và từ chối đảo khi phần đã nhận hoặc đã giao đã đi tiếp (đã lập hóa đơn…).
     */
    REVERSE
}
