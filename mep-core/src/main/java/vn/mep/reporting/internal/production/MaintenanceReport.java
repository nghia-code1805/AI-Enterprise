package vn.mep.reporting.internal.production;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.PageResult;

/**
 * Bảo trì theo thiết bị (thiết kế GĐ 5 lát 4 mục 7): giờ dừng, phiếu định kỳ có hạn trong kỳ, chi phí theo ngày chứng từ.
 *
 * @param notes giới hạn của cách tính, hiện cùng báo cáo
 * @param total cộng mọi thiết bị, không chỉ trang đang xem
 */
public record MaintenanceReport(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        boolean costVisible,
        List<String> notes,
        MaintenanceAmounts total,
        PageResult<MaintenanceRow> rows) {

    static List<String> notes(long ongoing) {
        List<String> notes = new ArrayList<>(List.of(
                "Số lần hỏng đếm theo ngày bắt đầu; giờ mất của lần dừng vắt qua hai kỳ chia theo tỷ lệ thời gian.",
                "Chi phí chưa gồm tiền công thợ của doanh nghiệp và sửa chữa lớn ghi vào 242 hoặc nguyên giá."));
        if (ongoing > 0) {
            notes.add(DowntimeShares.ongoingNote(ongoing));
        }
        return List.copyOf(notes);
    }

    public record MaintenanceRow(UUID equipmentId, String code, String name, MaintenanceAmounts amounts) {}

    /**
     * @param breakdowns            số lần hỏng bắt đầu trong kỳ, đã kết thúc
     * @param lostHours             giờ mất tính vào khả dụng, mọi lý do trừ bảo trì có kế hoạch
     * @param averageBreakdownHours giờ mất trọn vẹn trung bình của một lần hỏng, hai số lẻ; trống khi không hỏng lần nào
     * @param onTimeOrders          phiếu định kỳ có hạn trong kỳ, làm xong đúng hạn hoặc sớm hơn
     * @param lateOrders            phiếu định kỳ có hạn trong kỳ, làm xong muộn hoặc đã quá hạn mà còn mở
     * @param partsCost             ba số tiền trống khi không được xem giá vốn
     */
    public record MaintenanceAmounts(
            long breakdowns,
            BigDecimal lostHours,
            BigDecimal maintenanceHours,
            @Nullable BigDecimal averageBreakdownHours,
            long ongoingDowntimes,
            long onTimeOrders,
            long lateOrders,
            @Nullable BigDecimal partsCost,
            @Nullable BigDecimal serviceCost,
            @Nullable BigDecimal totalCost) {

        static MaintenanceAmounts of(MaintenanceFigures.Numbers numbers, boolean costVisible) {
            return new MaintenanceAmounts(
                    numbers.breakdowns(),
                    Amounts.quantity(numbers.lostHours()),
                    Amounts.quantity(numbers.maintenanceHours()),
                    numbers.breakdowns() > 0
                            ? Amounts.divide(numbers.breakdownHours(), BigDecimal.valueOf(numbers.breakdowns()), 2)
                            : null,
                    numbers.ongoing(),
                    numbers.onTime(),
                    numbers.late(),
                    costVisible ? Amounts.vnd(numbers.parts()) : null,
                    costVisible ? Amounts.vnd(numbers.services()) : null,
                    costVisible ? Amounts.vnd(numbers.parts().add(numbers.services())) : null);
        }
    }
}
