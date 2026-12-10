package vn.mep.masterdata.internal;

/**
 * Trạng thái của bản ghi dữ liệu chủ không có vòng duyệt (tổ chức, đơn vị tính, kho, vị trí, mặt hàng). Dữ liệu chủ không xóa
 * cứng (mục 12): ngừng dùng là {@link #INACTIVE}; bản ghi vẫn đọc được và chứng từ cũ vẫn trỏ tới nó, chứng từ mới không chọn
 * được (ADR 0028).
 */
public enum MasterStatus {
    ACTIVE,
    INACTIVE
}
