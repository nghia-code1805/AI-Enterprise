package vn.mep.platform.internal.approval;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Comparator;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Luật chọn luồng duyệt theo giá trị chứng từ (ADR 0022): dùng chung cho lúc trình, duyệt và cho phần cảnh báo cấu hình, để cảnh báo
 * không nói khác điều sẽ xảy ra.
 */
final class FlowSelection {

    /** Thứ tự chọn luồng: ưu tiên cao nhất, rồi cận dưới cao nhất (không có cận dưới xếp cuối), rồi id. */
    private static final Comparator<ApprovalFlow> PREFERENCE = Comparator.comparingInt(ApprovalFlow::getPriority)
            .reversed()
            .thenComparing(ApprovalFlow::getMinAmount, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(flow -> flow.requireId().toString());

    private FlowSelection() {}

    /**
     * Luồng áp dụng trong số các luồng đang dùng của một loại; rỗng khi không luồng nào khớp. Chứng từ có giá trị thì khớp khoảng
     * {@code [min, max)}; không có giá trị thì chỉ khớp luồng không giới hạn.
     */
    static Optional<ApprovalFlow> select(Collection<ApprovalFlow> active, @Nullable BigDecimal amount) {
        return active.stream().filter(flow -> covers(flow, amount)).min(PREFERENCE);
    }

    private static boolean covers(ApprovalFlow flow, @Nullable BigDecimal amount) {
        BigDecimal min = flow.getMinAmount();
        BigDecimal max = flow.getMaxAmount();
        if (amount == null) {
            return min == null && max == null;
        }
        return (min == null || min.compareTo(amount) <= 0) && (max == null || max.compareTo(amount) > 0);
    }
}
