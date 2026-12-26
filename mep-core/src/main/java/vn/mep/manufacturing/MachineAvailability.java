package vn.mep.manufacturing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Cổng đọc máy và lúc máy không dùng được để xếp lịch xưởng (ADR 0065, đảo phụ thuộc): {@code manufacturing} khai, {@code maintenance}
 * cài, vì {@code maintenance} đã phụ thuộc {@code manufacturing}. Đúng một bean. Gọi trong transaction, không kiểm quyền.
 */
public interface MachineAvailability {

    /** Thiết bị đang dùng của các trung tâm công việc, xếp theo mã. */
    List<Machine> machines(Set<UUID> workCenterIds);

    /**
     * @param upkeeps phiếu bảo trì đang mở, xếp theo ngày dự kiến rồi mã
     * @param stop    lần dừng chưa kết thúc; trống khi máy đang chạy
     */
    record Machine(
            UUID id,
            String code,
            UUID workCenterId,
            List<Upkeep> upkeeps,
            @Nullable Stop stop) {}

    /** Phiếu bảo trì đang mở; ngày và số giờ dự kiến có thể chưa có. */
    record Upkeep(
            String orderCode,
            @Nullable LocalDate plannedOn,
            @Nullable BigDecimal hours) {}

    /** @param expectedEndAt dự kiến chạy lại, có thể chưa rõ */
    record Stop(Instant startedAt, @Nullable Instant expectedEndAt) {}
}
