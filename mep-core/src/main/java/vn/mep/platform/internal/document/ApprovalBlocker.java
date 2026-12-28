package vn.mep.platform.internal.document;

/** Vì sao một người không duyệt được chứng từ đang chờ. */
public enum ApprovalBlocker {
    /** Không giữ quyền duyệt của loại chứng từ. */
    PERMISSION,
    /** Giữ quyền duyệt nhưng ở đơn vị khác. */
    SCOPE,
    /** Là người lập. */
    SELF,
    /** Đã duyệt một cấp khác. */
    OTHER_LEVEL,
    /** Đã sửa chứng từ. */
    EDITED,
    /** Đã trình chứng từ. */
    SUBMITTED,
    /** Đã trả chứng từ về nháp. */
    RETURNED,
    /** Doanh nghiệp chưa có luồng duyệt khớp mà chứng từ bắt buộc phải có. */
    FLOW_MISSING,
    /** Không giữ vai trò của cấp đang chờ. */
    ROLE
}
