package vn.mep.masterdata.internal.partner;

/**
 * Trạng thái của liên kết bù trừ (mục 3, ADR 0028). {@link #PENDING}: đã đề nghị, chờ người khác duyệt; {@link #ACTIVE}: bù trừ
 * được; {@link #INACTIVE}: đã ngừng (cuối đường: nối lại thì lập liên kết mới và duyệt lại); {@link #CANCELLED}: đề nghị lập sai
 * hoặc không được duyệt.
 */
public enum LinkStatus {
    PENDING,
    ACTIVE,
    INACTIVE,
    CANCELLED
}
