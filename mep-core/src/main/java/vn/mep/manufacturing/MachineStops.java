package vn.mep.manufacturing;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Cổng ghi và đọc lần dừng máy cho trạm xưởng (ADR 0066, đảo phụ thuộc như {@link MachineAvailability}): {@code manufacturing} khai,
 * {@code maintenance} cài. Đúng một bean. Gọi trong transaction. Không kiểm quyền: người gọi đã kiểm máy thuộc trung tâm của trạm.
 */
public interface MachineStops {

    /** Lý do công nhân báo được ở trạm; dừng bảo trì thì tổ bảo trì ghi. */
    enum MachineStopReason {
        BREAKDOWN,
        SETUP,
        NO_MATERIAL,
        NO_OPERATOR,
        NO_ORDER,
        OTHER
    }

    /** @param endedAt trống khi máy còn đang dừng */
    record StopTime(
            UUID equipmentId, Instant startedAt, @Nullable Instant endedAt) {}

    /** Các lần dừng chưa hủy có phần nằm trong {@code [from, to)}, mọi lý do. */
    List<StopTime> between(Set<UUID> equipmentIds, Instant from, Instant to);

    /**
     * Ghi máy dừng từ bây giờ.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-MNT-DOWNTIME-OVERLAP} khi máy đang dừng
     */
    void stop(UUID equipmentId, MachineStopReason reason, String note);

    /**
     * Kết thúc lần đang dừng của máy; giờ mất tính theo ca của trung tâm công việc.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-MNT-DOWNTIME-INVALID} khi máy không dừng, hoặc đang dừng bảo trì
     */
    void resume(UUID equipmentId, String note);
}
