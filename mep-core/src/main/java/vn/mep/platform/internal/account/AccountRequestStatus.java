package vn.mep.platform.internal.account;

/** Trạng thái yêu cầu tài khoản ({@code plt.account_request.status}); chỉ đi tiến, không lùi (trigger {@code MEP05}). */
public enum AccountRequestStatus {

    /** Chờ bên vận hành nhận. */
    PENDING,

    /** Một bên vận hành đã nhận, đang xử lý ở Keycloak. */
    CLAIMED,

    /** Đã tạo hoặc khóa xong ở Keycloak. */
    DONE,

    /** Bị từ chối kèm lý do. */
    REJECTED;

    /** Còn mở: chưa xong và chưa bị từ chối. */
    public boolean isOpen() {
        return this == PENDING || this == CLAIMED;
    }
}
