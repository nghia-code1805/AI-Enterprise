package vn.mep.accounting.internal.openitem;

/** Trạng thái lần khớp: hủy thì số đã khớp trả về các khoản mở, lần khớp giữ lại làm lịch sử. */
public enum ClearingStatus {
    ACTIVE,
    CANCELLED
}
