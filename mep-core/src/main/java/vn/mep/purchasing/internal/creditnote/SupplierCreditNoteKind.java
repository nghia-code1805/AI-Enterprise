package vn.mep.purchasing.internal.creditnote;

/** Loại chứng từ giảm công nợ; không đổi sau khi lập. */
public enum SupplierCreditNoteKind {
    /** Trả hàng: có số lượng, đóng lại giá tạm ở 3388. */
    RETURN,
    /** Giảm giá, chiết khấu, không trả hàng: chỉ có tiền, sửa giá trị tồn và 632. */
    ALLOWANCE
}
