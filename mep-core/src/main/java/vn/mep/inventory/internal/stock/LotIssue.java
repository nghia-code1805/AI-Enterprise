package vn.mep.inventory.internal.stock;

/** Vì sao lô của một dòng xuất khác lô đáng lẽ phải lấy (thiết kế GĐ 5 lát 5 mục 4.4); chỉ ghi nhận, không chặn. */
public enum LotIssue {
    /** Kho còn lô chưa hết hạn phải lấy trước. */
    SKIPPED_EARLIER,

    /** Lô của dòng đã hết hạn ở ngày phiếu. */
    EXPIRED
}
