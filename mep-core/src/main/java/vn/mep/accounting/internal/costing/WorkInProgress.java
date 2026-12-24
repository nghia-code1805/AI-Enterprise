package vn.mep.accounting.internal.costing;

import java.math.BigDecimal;
import java.util.List;
import vn.mep.manufacturing.ProductionActivity;
import vn.mep.platform.kernel.Amounts;

/**
 * Số sản phẩm dở dang của một lệnh ở cuối tháng (thiết kế GĐ 3 mục 9.3, bước 3).
 *
 * @param quantity   số dở dang: đã qua công đoạn đầu mà chưa hỏng, chưa nhập kho
 * @param equivalent số tương đương sản phẩm hoàn thành, theo giờ công chuẩn của các công đoạn đã qua
 */
record WorkInProgress(BigDecimal quantity, BigDecimal equivalent) {

    private static final WorkInProgress NONE = new WorkInProgress(BigDecimal.ZERO, BigDecimal.ZERO);

    /** Lệnh đã đóng không còn dở dang; lệnh không có quy trình coi mọi sản phẩm chưa nhập là dở dang. */
    static WorkInProgress of(ProductionActivity activity) {
        if (activity.closed()) {
            return NONE;
        }
        BigDecimal left = activity.receivedToDate().add(activity.rejectedToDate());
        List<ProductionActivity.Operation> operations = activity.operations();
        if (operations.isEmpty()) {
            BigDecimal open = activity.order().quantity().subtract(left).max(BigDecimal.ZERO);
            return new WorkInProgress(open, open);
        }
        BigDecimal hours = operations.stream()
                .map(ProductionActivity.Operation::standardLaborHours)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal weighted = BigDecimal.ZERO;
        BigDecimal passed = BigDecimal.ZERO;
        BigDecimal rejectedLater = BigDecimal.ZERO;
        // Đi từ công đoạn cuối về đầu để cộng dần số hỏng ở các công đoạn sau.
        for (int i = operations.size() - 1; i >= 0; i--) {
            ProductionActivity.Operation operation = operations.get(i);
            passed = operation
                    .goodToDate()
                    .subtract(rejectedLater)
                    .subtract(left)
                    .max(BigDecimal.ZERO);
            // Quy trình không khai giờ chuẩn thì coi mọi công đoạn nặng như nhau.
            BigDecimal weight = hours.signum() == 0 ? BigDecimal.ONE : operation.standardLaborHours();
            weighted = weighted.add(weight.multiply(passed));
            rejectedLater = rejectedLater.add(operation.rejectedToDate());
        }
        BigDecimal total = hours.signum() == 0 ? BigDecimal.valueOf(operations.size()) : hours;
        return new WorkInProgress(passed, Amounts.divide(weighted, total, Amounts.QUANTITY_SCALE));
    }
}
