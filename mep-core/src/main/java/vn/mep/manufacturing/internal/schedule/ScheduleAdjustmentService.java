package vn.mep.manufacturing.internal.schedule;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Người lập lịch can thiệp (LX-4, thiết kế GĐ 5 lát 6 mục 6): ưu tiên lệnh và ghim giờ công đoạn. Chỉ có tác dụng từ lần xếp lịch sau. Chưa
 * đặt thì {@code expectedRevision} là 0. Đặt cho lệnh rồi lệnh đóng thì không phải dọn: lần xếp lịch bỏ qua.
 */
@Service
public class ScheduleAdjustmentService {

    static final String PRIORITY_TOPIC = "mfg.schedule_priority";
    static final String PIN_TOPIC = "mfg.schedule_pin";

    private final SchedulePriorityRepository priorities;
    private final SchedulePinRepository pins;
    private final JdbcClient jdbc;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    ScheduleAdjustmentService(
            SchedulePriorityRepository priorities,
            SchedulePinRepository pins,
            JdbcClient jdbc,
            ManufacturingLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.priorities = priorities;
        this.pins = pins;
        this.jdbc = jdbc;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Page<SchedulePriority> priorities(Pageable pageable) {
        return priorities.ofOpenOrders(pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Page<SchedulePin> pins(Pageable pageable) {
        return pins.ofOpenOrders(pageable);
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code ORDER_NOT_OPEN}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public SchedulePriority prioritize(UUID orderId, long expectedRevision, int priority) {
        locks.lock(PRIORITY_TOPIC);
        requireOpen("mfg.production_order o where o.id = :id", orderId, "lệnh sản xuất");
        SchedulePriority row = priorities.findByProductionOrderId(orderId).orElse(null);
        requireRevision(row == null ? 0 : row.revision(), expectedRevision);
        if (row == null) {
            row = new SchedulePriority(orderId);
        }
        row.change(priority);
        SchedulePriority saved = priorities.saveAndFlush(row);
        platform.notifyChange(PRIORITY_TOPIC, orderId);
        return saved;
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public void removePriority(UUID orderId, long expectedRevision) {
        locks.lock(PRIORITY_TOPIC);
        SchedulePriority row = priorities
                .findByProductionOrderId(orderId)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Lệnh " + orderId + " chưa có số ưu tiên."));
        requireRevision(row.revision(), expectedRevision);
        priorities.delete(row);
        platform.notifyChange(PRIORITY_TOPIC, orderId);
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code ORDER_NOT_OPEN}, {@code SCHEDULE_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public SchedulePin pin(UUID operationId, long expectedRevision, Instant startAt) {
        locks.lock(PIN_TOPIC);
        requireOpen(
                "mfg.production_order_operation op join mfg.production_order o on o.id = op.production_order_id"
                        + " where op.id = :id",
                operationId,
                "công đoạn");
        Instant at = startAt.truncatedTo(ChronoUnit.MINUTES);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        if (at.isBefore(now) || at.isAfter(now.plus(Duration.ofDays(ScheduleService.MAX_DAYS)))) {
            throw new BusinessException(
                    ManufacturingErrorCode.SCHEDULE_INVALID,
                    "Giờ ghim không hợp lệ.",
                    List.of(new FieldViolation(
                            "startAt", "Từ bây giờ tới " + ScheduleService.MAX_DAYS + " ngày sau.")));
        }
        SchedulePin row = pins.findByOperationId(operationId).orElse(null);
        requireRevision(row == null ? 0 : row.revision(), expectedRevision);
        if (row == null) {
            row = new SchedulePin(operationId);
        }
        row.change(at);
        SchedulePin saved = pins.saveAndFlush(row);
        platform.notifyChange(PIN_TOPIC, operationId);
        return saved;
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public void unpin(UUID operationId, long expectedRevision) {
        locks.lock(PIN_TOPIC);
        SchedulePin row = pins.findByOperationId(operationId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Công đoạn " + operationId + " chưa ghim giờ."));
        requireRevision(row.revision(), expectedRevision);
        pins.delete(row);
        platform.notifyChange(PIN_TOPIC, operationId);
    }

    private void requireOpen(String from, UUID id, String what) {
        boolean open = jdbc.sql("select o.status = 'APPROVED' and o.closed_on is null from " + from)
                .param("id", id)
                .query(Boolean.class)
                .optional()
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id));
        if (!open) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_NOT_OPEN, "Lệnh chưa duyệt hoặc đã đóng nên không vào lịch.");
        }
    }

    private static void requireRevision(long actual, long expected) {
        if (actual != expected) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "Dữ liệu đã đổi; tải lại rồi thử lại.");
        }
    }
}
