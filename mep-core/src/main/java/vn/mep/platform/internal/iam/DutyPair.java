package vn.mep.platform.internal.iam;

import java.util.List;
import java.util.Set;

/**
 * Một cặp việc không được cùng một người làm (mục 10.3): người giữ ít nhất một quyền ở {@code left} <b>và</b> ít nhất một
 * quyền ở {@code right} là xung đột. Hai phía rời nhau và mỗi phần tử là mã quyền đầy đủ.
 *
 * @param code  mã cặp, lưu ở {@code plt.duty_exception.pair_code}
 * @param title tên cặp bằng tiếng Việt, hiện cho người giao vai trò
 * @param left  các quyền của phía thứ nhất
 * @param right các quyền của phía thứ hai
 */
public record DutyPair(String code, String title, List<String> left, List<String> right) {

    public DutyPair {
        left = List.copyOf(left);
        right = List.copyOf(right);
        if (left.isEmpty() || right.isEmpty() || left.stream().anyMatch(right::contains)) {
            throw new IllegalArgumentException("Hai phía của cặp " + code + " phải không rỗng và rời nhau");
        }
    }

    /** {@code true} khi {@code codes} chứa quyền của cả hai phía. */
    public boolean conflictsWith(Set<String> codes) {
        return left.stream().anyMatch(codes::contains) && right.stream().anyMatch(codes::contains);
    }
}
