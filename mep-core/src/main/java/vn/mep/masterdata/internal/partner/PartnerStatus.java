package vn.mep.masterdata.internal.partner;

/**
 * Trạng thái của khách hàng và nhà cung cấp (ADR 0028). {@link #DRAFT}: mới tạo, chờ người khác duyệt, chưa dùng được ở chứng
 * từ; {@link #ACTIVE}: đã duyệt, dùng được; {@link #INACTIVE}: ngừng dùng, vẫn đọc được (không xóa cứng, mục 12).
 */
public enum PartnerStatus {
    DRAFT,
    ACTIVE,
    INACTIVE
}
