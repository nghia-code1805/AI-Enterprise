package vn.mep.reporting.internal.production;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PageResult;

/**
 * Chi phí nhân công trên một sản phẩm của các tháng tròn đã chốt giá thành.
 *
 * @param notes          giới hạn của cách tính, hiện cùng báo cáo
 * @param totalLaborCost chi phí của mọi mặt hàng; trống khi không được xem giá vốn
 */
public record LaborCostReport(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        boolean costVisible,
        List<String> notes,
        @Nullable BigDecimal totalLaborCost,
        PageResult<LaborCostRow> rows) {

    static final List<String> NOTES = List.of(
            "Tháng có nhiều dở dang thì số của riêng tháng đó lệch; xem khoảng dài hơn thì đúng dần.",
            "Nhân công nằm trong bán thành phẩm không cộng vào sản phẩm dùng nó.");

    /** @param costPerUnit chi phí / số nhập kho, VND nguyên; trống khi chưa nhập kho hoặc không được xem giá vốn */
    public record LaborCostRow(
            UUID itemId,
            String code,
            String name,
            BigDecimal receivedQuantity,
            String uomCode,
            @Nullable BigDecimal laborCost,
            @Nullable BigDecimal costPerUnit) {}
}
