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
 * Hiệu suất thiết bị theo trung tâm công việc. Khả dụng mới là số gần đúng nên chưa có số OEE tổng (TK-61).
 *
 * @param ongoingDowntimes số lần dừng chưa ghi giờ kết thúc, chưa tính vào khả dụng
 * @param notes            giới hạn của cách tính, hiện cùng báo cáo
 */
public record EquipmentEfficiency(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        long ongoingDowntimes,
        List<String> notes,
        PageResult<EquipmentRow> rows) {

    static List<String> notes(long ongoing) {
        List<String> notes = new ArrayList<>(List.of(
                "Khả dụng = giờ máy đã báo / (giờ máy đã báo + giờ mất). Đây là số gần đúng: giờ máy không ai báo thì không thấy, nên chưa"
                        + " tính OEE tổng.",
                "Bảo trì có kế hoạch không trừ vào khả dụng."));
        if (ongoing > 0) {
            notes.add(DowntimeShares.ongoingNote(ongoing));
        }
        return List.copyOf(notes);
    }

    /**
     * @param standardMachineHours giờ máy chuẩn cho mọi sản phẩm đã làm, kể cả hỏng
     * @param lostHours            giờ mất tính vào khả dụng; lần dừng vắt qua hai kỳ thì chia theo tỷ lệ thời gian
     * @param maintenanceHours     giờ mất vì bảo trì có kế hoạch, không trừ vào khả dụng
     * @param availabilityPercent  giờ đã báo / (giờ đã báo + giờ mất), hai số lẻ; trống khi cả hai đều bằng 0
     * @param performancePercent   giờ chuẩn / giờ đã báo, hai số lẻ; trống khi chưa báo giờ máy
     * @param qualityPercent       số đạt / (số đạt + số hỏng), hai số lẻ; trống khi chưa báo số nào
     */
    public record EquipmentRow(
            UUID workCenterId,
            String code,
            String name,
            BigDecimal standardMachineHours,
            BigDecimal reportedMachineHours,
            BigDecimal lostHours,
            BigDecimal maintenanceHours,
            @Nullable BigDecimal availabilityPercent,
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
                    Amounts.quantity(center.lostHours()),
                    Amounts.quantity(center.maintenanceHours()),
                    percent(center.reportedHours(), center.reportedHours().add(center.lostHours())),
                    percent(center.standardHours(), center.reportedHours()),
                    center.output().good(),
                    center.output().rejected(),
                    ScrapReport.ScrapAmounts.percent(center.output().good(), center.output()));
        }

        private static @Nullable BigDecimal percent(BigDecimal part, BigDecimal whole) {
            return whole.signum() > 0 ? Amounts.divide(part.movePointRight(2), whole, 2) : null;
        }
    }
}
