package vn.mep.masterdata.internal.partner;

/**
 * Trạng thái của khách hàng và nhà cung cấp (ADR 0028). {@link #DRAFT}: mới tạo, chờ người khác duyệt, chưa dùng được ở chứng
 * từ; {@link #ACTIVE}: đã duyệt, dùng được; {@link #INACTIVE}: ngừng dùng, vẫn đọc được (không xóa cứng, mục 12);
 * {@link #CANCELLED}: bản nháp lập sai hoặc không được duyệt, đã hủy (cuối đường, nhả mã và mã số thuế).
 */
public enum PartnerStatus {
    DRAFT,
    ACTIVE,
    INACTIVE,
    CANCELLED
}
