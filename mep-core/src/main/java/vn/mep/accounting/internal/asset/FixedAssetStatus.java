package vn.mep.accounting.internal.asset;

/** Trạng thái thẻ tài sản cố định. */
public enum FixedAssetStatus {
    /** Đang dùng: vào bảng khấu hao. */
    ACTIVE,
    /** Hóa đơn mua sinh ra thẻ đã bị đảo (ADR 0068). */
    CANCELLED,
    /** Đã ghi giảm: thanh lý, nhượng bán, mất hoặc hỏng (ADR 0070). */
    DISPOSED
}
