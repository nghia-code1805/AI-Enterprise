package vn.mep.quality.internal.inspection;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** Nội dung một chỉ tiêu; ngưỡng chỉ có ở loại đo và có ít nhất một đầu. */
public record Criterion(
        String name,
        CriterionKind kind,
        @Nullable BigDecimal lowerLimit,
        @Nullable BigDecimal upperLimit) {

    /** Giá trị đo có nằm trong ngưỡng không. */
    boolean within(BigDecimal value) {
        return (lowerLimit == null || value.compareTo(lowerLimit) >= 0)
                && (upperLimit == null || value.compareTo(upperLimit) <= 0);
    }
}
