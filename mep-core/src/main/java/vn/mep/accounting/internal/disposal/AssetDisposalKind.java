package vn.mep.accounting.internal.disposal;

/** Hình thức ghi giảm. */
public enum AssetDisposalKind {
    /** Thanh lý. */
    SCRAP,
    /** Nhượng bán: chờ gắn hóa đơn bán. */
    SALE,
    /** Mất hoặc hỏng: giá trị còn lại vào 1381 được khi chưa rõ nguyên nhân. */
    LOSS
}
