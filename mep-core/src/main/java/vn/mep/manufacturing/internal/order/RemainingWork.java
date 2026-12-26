package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Số còn phải làm ở từng công đoạn của một lệnh (thiết kế GĐ 5 lát 6 mục 4); thuần Java, dùng chung cho lịch xưởng và trạm. */
public final class RemainingWork {

    private RemainingWork() {}

    /** Số đã làm ở một công đoạn. */
    public record Done(BigDecimal good, BigDecimal rejected) {}

    /**
     * @param quantity số lượng của lệnh
     * @param done     số đã làm theo thứ tự công đoạn
     * @return số còn phải làm theo cùng thứ tự; công đoạn sau không nhận nhiều hơn số công đoạn trước sẽ giao
     */
    public static List<BigDecimal> of(BigDecimal quantity, List<Done> done) {
        List<BigDecimal> remaining = new ArrayList<>();
        BigDecimal incoming = quantity;
        for (int i = 0; i < done.size(); i++) {
            Done step = done.get(i);
            BigDecimal left = quantity.subtract(step.good());
            if (i > 0) {
                left = left.min(incoming.subtract(step.good()).subtract(step.rejected()));
            }
            left = left.max(BigDecimal.ZERO);
            incoming = step.good().add(left);
            remaining.add(left);
        }
        return List.copyOf(remaining);
    }
}
