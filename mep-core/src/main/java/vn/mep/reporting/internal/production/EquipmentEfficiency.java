package vn.mep.reporting.internal.production;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.PageResult;

/**
 * Hiệu suất thiết bị theo trung tâm công việc. Mới có hai trong ba phần của OEE nên không có số OEE tổng.
 *
 * @param notes giới hạn của cách tính, hiện cùng báo cáo
 */
public record EquipmentEfficiency(
        Instant dataAsOf, LocalDate from, LocalDate to, List<String> notes, PageResult<EquipmentRow> rows) {

    static final List<String> NOTES = List.of("Chưa có phần khả dụng (thời gian máy dừng), nên chưa tính OEE tổng.");

    /**
     * @param standardMachineHours giờ máy chuẩn cho mọi sản phẩm đã làm, kể cả hỏng
     * @param performancePercent   giờ chuẩn / giờ đã báo, hai số lẻ; trống khi chưa báo giờ máy
     * @param qualityPercent       số đạt / (số đạt + số hỏng), hai số lẻ; trống khi chưa báo số nào
     */
    public record EquipmentRow(
            UUID workCenterId,
            String code,
            String name,
            BigDecimal standardMachineHours,
            BigDecimal reportedMachineHours,
            @Nullable BigDecimal performancePercent,
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity,
            @Nullable BigDecimal qualityPercent) {

        static EquipmentRow of(EquipmentFigures.Center center) {
            return new EquipmentRow(
                    center.workCenterId(),
                    center.code(),
                    center.name(),
                    Amounts.quantity(center.standardHours()),
                    center.reportedHours(),
                    center.reportedHours().signum() > 0
                            ? Amounts.divide(center.standardHours().movePointRight(2), center.reportedHours(), 2)
                            : null,
                    center.output().good(),
                    center.output().rejected(),
                    ScrapReport.ScrapAmounts.percent(center.output().good(), center.output()));
        }
    }
}
