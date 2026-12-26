package vn.mep.manufacturing.internal.schedule;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Yêu cầu xếp lịch xưởng và xem các lần chạy (ADR 0065). Việc xếp ở {@link ScheduleRunner}, chạy ở core-worker. */
@Service
public class ScheduleService {

    static final String TOPIC = "mfg.schedule_run";

    static final int MAX_DAYS = 180;

    private static final int DEFAULT_DAYS = 60;

    /** Lần chạy chưa xong sau chừng này coi như hỏng: yêu cầu mới thay nó, để một sự cố không khóa việc xếp lịch mãi. */
    private static final Duration STALE_AFTER = Duration.ofMinutes(15);

    private final ScheduleRunRepository runs;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    ScheduleService(ScheduleRunRepository runs, ManufacturingLocks locks, PlatformApi platform, Clock clock) {
        this.runs = runs;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    /**
     * Yêu cầu xếp lịch từ bây giờ tới {@code until}; trống là 60 ngày.
     *
     * @throws BusinessException {@code SCHEDULE_INVALID}, {@code SCHEDULE_RUNNING}
     */
    @PreAuthorize("hasAuthority('manufacturing.plan:create')")
    @Transactional
    public ScheduleRun request(@Nullable LocalDate until) {
        Instant now = clock.instant();
        LocalDateTime base = MachineTimes.wholeMinute(LocalDateTime.ofInstant(now, clock.getZone()));
        LocalDate last = until == null ? base.toLocalDate().plusDays(DEFAULT_DAYS) : until;
        if (last.isBefore(base.toLocalDate()) || last.isAfter(base.toLocalDate().plusDays(MAX_DAYS))) {
            throw new BusinessException(
                    ManufacturingErrorCode.SCHEDULE_INVALID,
                    "Yêu cầu xếp lịch không hợp lệ.",
                    List.of(new FieldViolation("until", "Ngày cuối từ hôm nay tới " + MAX_DAYS + " ngày sau.")));
        }
        locks.lock(TOPIC);
        ScheduleRun open = runs.findFirstByStatus(ScheduleRunStatus.REQUESTED).orElse(null);
        if (open != null) {
            Instant requestedAt = Objects.requireNonNull(open.getCreatedAt(), "createdAt");
            if (requestedAt.plus(STALE_AFTER).isAfter(now)) {
                throw new BusinessException(
                        ManufacturingErrorCode.SCHEDULE_RUNNING,
                        "Lần xếp lịch trước chưa xong, chờ nó xong rồi chạy lại.");
            }
            open.fail(now);
            runs.saveAndFlush(open);
            platform.notifyChange(TOPIC, open.requireId());
        }
        ScheduleRun run =
                runs.saveAndFlush(new ScheduleRun(base.atZone(clock.getZone()).toInstant(), last));
        platform.publish(ScheduleRequested.EVENT_TYPE, TOPIC, run.requireId(), new ScheduleRequested(run.requireId()));
        platform.notifyChange(TOPIC, run.requireId());
        return run;
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Page<ScheduleRun> page(Pageable pageable) {
        return runs.findAll(pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public ScheduleRun get(UUID id) {
        return runs.findById(id)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lần xếp lịch " + id));
    }
}
