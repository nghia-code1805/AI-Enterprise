package vn.mep.inventory.internal;

import vn.mep.platform.kernel.CurrentUser;

/**
 * Giá trị kho (đơn giá, giá trị dòng, giá trị tồn) là giá vốn, xem cần quyền nhạy cảm {@value #PERMISSION} (mục 10.1, thiết kế
 * GĐ 2 mục 11). Người thiếu quyền vẫn xem được số lượng; phần giá trị trả {@code null}.
 */
public final class CostVisibility {

    /** Quyền xem giá vốn (có từ GĐ 0, vai trò mẫu Giám đốc, Kế toán). */
    public static final String PERMISSION = "inventory.cost:read";

    private CostVisibility() {}

    /** Người dùng của request được xem giá trị kho; không có người dùng (job, handler) thì được. */
    public static boolean canSeeCost() {
        return CurrentUser.current().map(user -> user.hasPermission(PERMISSION)).orElse(true);
    }
}
