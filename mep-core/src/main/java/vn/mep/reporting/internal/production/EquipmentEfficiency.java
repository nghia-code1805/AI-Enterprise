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
 * Hiệu suất thiết bị và OEE theo trung tâm công việc (Q-7, thiết kế GĐ 5 lát 6 mục 7).
 *
 * @param ongoingDowntimes số lần dừng chưa ghi giờ kết thúc, chưa tính vào giờ mất
 * @param notes            cách tính và giới hạn, hiện cùng báo cáo
 */
public record EquipmentEfficiency(
        Instant dataAsOf,
        LocalDate from,
        LocalDate to,
        long ongoingDowntimes,
        List<String> notes,
        PageResult<EquipmentRow> rows) {

    static List<String> notes(EquipmentFigures figures) {
        List<String> notes = new ArrayList<>(List.of(
                "Khả dụng = giờ máy đã báo / (giờ kế hoạch - giờ dừng có kế hoạch). Giờ không ai báo tính là mất, xem cột giờ chưa rõ lý do.",
                "OEE = khả dụng x hiệu suất x chất lượng, tính từ số gốc rồi mới làm tròn.",
                "Bảo trì có kế hoạch và lúc không có việc là dừng có kế hoạch, không trừ vào khả dụng."));
        long open = figures.rows().stream()
                .filter(center -> center.plannedHours() == null)
                .count();
        if (open > 0) {
            notes.add(
                    "Có " + open
                            + " trung tâm chưa chốt đủ giờ kế hoạch của kỳ nên chưa có OEE; khả dụng của chúng là số gần đúng: giờ máy"
                            + " đã báo / (giờ máy đã báo + giờ mất). Giờ kế hoạch chốt mỗi đêm cho ngày hôm qua, từ ngày trung tâm khai năng lực.");
        }
        long over = figures.rows().stream()
                .map(EquipmentRow::of)
                .map(EquipmentRow::availabilityPercent)
                .filter(percent -> percent != null && percent.compareTo(HUNDRED) > 0)
                .count();
        if (over > 0) {
            notes.add("Có " + over + " trung tâm khả dụng trên 100%: xưởng làm ngoài giờ mà chưa khai ngày riêng.");
        }
        if (figures.ongoing() > 0) {
            notes.add(DowntimeShares.ongoingNote(figures.ongoing()));
        }
        return List.copyOf(notes);
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /**
     * @param plannedHours         giờ kế hoạch của kỳ; trống khi chưa chốt đủ mọi ngày
     * @param standardMachineHours giờ máy chuẩn cho mọi sản phẩm đã làm, kể cả hỏng
     * @param lostHours            giờ mất đã ghi, tính vào khả dụng; lần dừng vắt qua hai kỳ thì chia theo tỷ lệ thời gian
     * @param plannedStopHours     giờ dừng có kế hoạch (bảo trì, không có việc), không trừ vào khả dụng
     * @param unexplainedHours     giờ kế hoạch còn lại sau khi trừ dừng có kế hoạch, giờ đã báo và giờ mất; trống khi chưa có giờ kế hoạch
     * @param availabilityPercent  hai số lẻ; trống khi mẫu số bằng 0
     * @param performancePercent   giờ chuẩn / giờ đã báo, hai số lẻ; trống khi chưa báo giờ máy
     * @param qualityPercent       số đạt / (số đạt + số hỏng), hai số lẻ; trống khi chưa báo số nào
     * @param oeePercent           hai số lẻ; trống khi chưa có giờ kế hoạch
     */
    public record EquipmentRow(
            UUID workCenterId,
            String code,
            String name,
            @Nullable BigDecimal plannedHours,
            BigDecimal standardMachineHours,
            BigDecimal reportedMachineHours,
            BigDecimal lostHours,
            BigDecimal plannedStopHours,
            @Nullable BigDecimal unexplainedHours,
            @Nullable BigDecimal availabilityPercent,
            @Nullable BigDecimal performancePercent,
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity,
            @Nullable BigDecimal qualityPercent,
            @Nullable BigDecimal oeePercent) {

        static EquipmentRow of(EquipmentFigures.Center center) {
            BigDecimal reported = center.reportedHours();
            BigDecimal planned = center.plannedHours();
            BigDecimal runnable = planned == null ? null : planned.subtract(center.plannedStopHours());
            return new EquipmentRow(
                    center.workCenterId(),
                    center.code(),
                    center.name(),
                    planned,
                    Amounts.quantity(center.standardHours()),
                    reported,
                    Amounts.quantity(center.lostHours()),
                    Amounts.quantity(center.plannedStopHours()),
                    runnable == null
                            ? null
                            : Amounts.quantity(runnable.subtract(reported).subtract(center.lostHours())),
                    percent(reported, runnable == null ? reported.add(center.lostHours()) : runnable),
                    percent(center.standardHours(), reported),
                    center.output().good(),
                    center.output().rejected(),
                    ScrapReport.ScrapAmounts.percent(center.output().good(), center.output()),
                    runnable == null ? null : oee(center, runnable));
        }

        /** Rút gọn giờ đã báo ở khả dụng và hiệu suất: giờ chuẩn của số đạt / giờ máy phải chạy. */
        private static @Nullable BigDecimal oee(EquipmentFigures.Center center, BigDecimal runnable) {
            BigDecimal made = center.output().good().add(center.output().rejected());
            return made.signum() > 0
                    ? percent(center.standardHours().multiply(center.output().good()), runnable.multiply(made))
                    : percent(BigDecimal.ZERO, runnable);
        }

        private static @Nullable BigDecimal percent(BigDecimal part, BigDecimal whole) {
            return whole.signum() > 0 ? Amounts.divide(part.movePointRight(2), whole, 2) : null;
        }
    }
}
