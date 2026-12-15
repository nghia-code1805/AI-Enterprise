package vn.mep.finance.internal.cash;

/** Trạng thái quỹ: không xóa cứng (mục 12), ngừng dùng là {@link #INACTIVE}; phiếu cũ vẫn trỏ tới, phiếu mới không chọn được. */
public enum CashAccountStatus {
    ACTIVE,
    INACTIVE
}
