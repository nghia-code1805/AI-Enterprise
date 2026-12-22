package vn.mep.purchasing.internal;

import vn.mep.platform.kernel.CurrentUser;

/**
 * Giá mua là thông tin nhạy cảm (mục 10.1): đơn giá, chiết khấu, thành tiền của đơn mua và hóa đơn mua chỉ hiện cho người giữ
 * {@value #PERMISSION}; người khác thấy {@code null}. Ẩn ở controller (như {@code CostVisibility} của kho); client dịch vụ và
 * worker (không có người dùng) thấy đủ.
 */
public final class PriceVisibility {

    /** Quyền nhạy cảm "xem giá mua" (GĐ 0). */
    public static final String PERMISSION = "purchasing.price:read";

    private PriceVisibility() {}

    /** Người dùng của request được xem giá mua. */
    public static boolean visible() {
        return CurrentUser.current().map(user -> user.hasPermission(PERMISSION)).orElse(true);
    }
}
