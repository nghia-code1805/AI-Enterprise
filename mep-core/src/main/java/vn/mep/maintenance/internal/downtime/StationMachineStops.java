package vn.mep.maintenance.internal.downtime;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.EquipmentRepository;
import vn.mep.manufacturing.MachineStops;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/** Lần dừng máy báo từ trạm xưởng (ADR 0066). Giờ giữ tới giây: máy dừng rồi chạy lại trong cùng một phút vẫn ghi được. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class StationMachineStops implements MachineStops {

    private static final UUID NONE = new UUID(0, 0);
    private static final int NOTE_LENGTH = 500;

    private final JdbcClient jdbc;
    private final DowntimeRepository downtimes;
    private final DowntimeLedger ledger;
    private final EquipmentRepository equipment;
    private final MaintenanceLock lock;
    private final ManufacturingApi manufacturing;
    private final Clock clock;

    StationMachineStops(
            JdbcClient jdbc,
            DowntimeRepository downtimes,
            DowntimeLedger ledger,
            EquipmentRepository equipment,
            MaintenanceLock lock,
            ManufacturingApi manufacturing,
            Clock clock) {
        this.jdbc = jdbc;
        this.downtimes = downtimes;
        this.ledger = ledger;
        this.equipment = equipment;
        this.lock = lock;
        this.manufacturing = manufacturing;
        this.clock = clock;
    }

    @Override
    public List<StopTime> between(Set<UUID> equipmentIds, Instant from, Instant to) {
        if (equipmentIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select equipment_id, started_at, ended_at from mnt.downtime
                        where equipment_id in (:ids) and cancelled_at is null and started_at < :to and (ended_at is null or ended_at > :from)
                        order by started_at
                        """)
                .param("ids", equipmentIds)
                .param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to))
                .query((rs, row) -> new StopTime(
                        rs.getObject("equipment_id", UUID.class),
                        rs.getTimestamp("started_at").toInstant(),
                        instant(rs.getTimestamp("ended_at"))))
                .list();
    }

    @Override
    public void stop(UUID equipmentId, MachineStopReason reason, String note) {
        lock.acquire();
        Equipment machine = machine(equipmentId);
        Downtime.Content content =
                new Downtime.Content(now(), null, null, null, DowntimeReason.valueOf(reason.name()), cut(note));
        ledger.requireValid(machine, content, NONE);
        ledger.save(new Downtime(machine, content));
    }

    @Override
    public void resume(UUID equipmentId, String note) {
        lock.acquire();
        Equipment machine = machine(equipmentId);
        Instant now = now();
        Downtime stopped =
                downtimes.overlapping(equipmentId, NONE, now, DowntimeLedger.FAR_FUTURE, Limit.unlimited()).stream()
                        .filter(downtime -> downtime.getEndedAt() == null)
                        .findFirst()
                        .orElseThrow(() -> refused("Máy " + machine.getCode() + " không đang dừng."));
        if (stopped.getReason() == DowntimeReason.MAINTENANCE) {
            throw refused("Máy " + machine.getCode() + " đang dừng bảo trì; tổ bảo trì báo chạy lại.");
        }
        Instant start = stopped.getStartedAt();
        Instant end = now.isAfter(start) ? now : start.plusSeconds(1);
        String before = stopped.getNote();
        Downtime.Content content = new Downtime.Content(
                start,
                end,
                stopped.getExpectedEndAt(),
                lostHours(machine, start, end),
                stopped.getReason(),
                cut(before == null ? note : before + " " + note));
        stopped.change(content);
        ledger.save(stopped);
    }

    /** Giờ mở cửa của trung tâm trong lúc dừng; trung tâm chưa khai năng lực thì cả khoảng dừng. */
    private BigDecimal lostHours(Equipment machine, Instant from, Instant to) {
        BigDecimal clockHours = DowntimeLedger.clockHours(from, to);
        UUID center = machine.getWorkCenterId();
        return center == null
                ? clockHours
                : manufacturing
                        .workingHours(center, local(from), local(to))
                        .orElse(clockHours)
                        .min(clockHours);
    }

    private Equipment machine(UUID equipmentId) {
        return equipment
                .findById(equipmentId)
                .filter(row -> row.getStatus() == UsageStatus.ACTIVE)
                .orElseThrow(() -> refused("Thiết bị không có hoặc đã ngừng dùng."));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone());
    }

    private static String cut(String note) {
        return note.length() <= NOTE_LENGTH ? note : note.substring(0, NOTE_LENGTH);
    }

    private static @Nullable Instant instant(@Nullable Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static BusinessException refused(String message) {
        return DowntimeLedger.invalid(List.of(new FieldViolation("equipmentId", message)));
    }
}
