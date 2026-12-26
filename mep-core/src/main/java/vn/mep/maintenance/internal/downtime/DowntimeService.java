package vn.mep.maintenance.internal.downtime;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.EquipmentRepository;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Giờ dừng máy (thiết kế GĐ 5 lát 4 mục 7; quyền {@code maintenance.downtime:read|create|update}). Giờ mất sản xuất do người ghi nhập
 * (TK-59); hệ thống chỉ gợi ý theo lịch của trung tâm công việc.
 */
@Service
public class DowntimeService {

    private static final int MAX_SUGGESTION_DAYS = 366;
    private static final UUID NONE = new UUID(0, 0);

    private final DowntimeRepository downtimes;
    private final DowntimeLedger ledger;
    private final EquipmentRepository equipment;
    private final MaintenanceLock lock;
    private final MasterDataApi masterData;
    private final ManufacturingApi manufacturing;
    private final Clock clock;

    DowntimeService(
            DowntimeRepository downtimes,
            DowntimeLedger ledger,
            EquipmentRepository equipment,
            MaintenanceLock lock,
            MasterDataApi masterData,
            ManufacturingApi manufacturing,
            Clock clock) {
        this.downtimes = downtimes;
        this.ledger = ledger;
        this.equipment = equipment;
        this.lock = lock;
        this.masterData = masterData;
        this.manufacturing = manufacturing;
        this.clock = clock;
    }

    /**
     * @param ongoing chỉ lấy lần còn đang dừng
     * @param from    ngày đầu, {@code to} ngày cuối: lấy lần dừng có phần nằm trong khoảng; trống là không giới hạn
     */
    public record Filter(
            @Nullable UUID equipmentId,
            @Nullable DowntimeReason reason,
            boolean ongoing,
            @Nullable LocalDate from,
            @Nullable LocalDate to) {}

    @PreAuthorize("hasAuthority('maintenance.downtime:read')")
    @Transactional(readOnly = true)
    public Page<Downtime> page(Filter filter, Pageable pageable) {
        LocalDate from = filter.from();
        LocalDate to = filter.to();
        return downtimes.page(
                filter.equipmentId(),
                filter.reason(),
                filter.ongoing(),
                from == null ? Instant.EPOCH : startOf(from),
                to == null ? DowntimeLedger.FAR_FUTURE : startOf(to.plusDays(1)),
                pageable);
    }

    @PreAuthorize("hasAuthority('maintenance.downtime:read')")
    @Transactional(readOnly = true)
    public Downtime get(UUID id) {
        return find(id);
    }

    /**
     * Gợi ý giờ mất: giờ mở cửa của trung tâm công việc trong khoảng dừng; trống khi thiết bị không thuộc trung tâm nào hoặc trung tâm
     * chưa khai năng lực.
     *
     * @throws BusinessException {@code DOWNTIME_INVALID} khi khoảng giờ ngược hoặc dài quá 366 ngày
     */
    @PreAuthorize("hasAuthority('maintenance.downtime:read')")
    @Transactional(readOnly = true)
    public Optional<BigDecimal> suggestLostHours(UUID equipmentId, Instant from, Instant to) {
        if (!to.isAfter(from) || Duration.between(from, to).toDays() > MAX_SUGGESTION_DAYS) {
            throw DowntimeLedger.invalid(
                    List.of(new FieldViolation("to", "Phải sau giờ bắt đầu và cách tối đa 366 ngày.")));
        }
        UUID center = equipment
                .findById(equipmentId)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy thiết bị " + equipmentId))
                .getWorkCenterId();
        return center == null ? Optional.empty() : manufacturing.workingHours(center, local(from), local(to));
    }

    private LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone());
    }

    /** @throws BusinessException {@code DOWNTIME_INVALID}, {@code DOWNTIME_OVERLAP}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('maintenance.downtime:create')")
    @Transactional
    public Downtime create(UUID equipmentId, Downtime.Content content) {
        lock.acquire();
        Equipment machine = equipment
                .findById(equipmentId)
                .filter(row -> row.getStatus() == UsageStatus.ACTIVE)
                .orElseThrow(() -> DowntimeLedger.invalid(
                        List.of(new FieldViolation("equipmentId", "Thiết bị không có hoặc đã ngừng dùng."))));
        requireScope("maintenance.downtime:create", machine);
        ledger.requireValid(machine, content, NONE);
        return ledger.save(new Downtime(machine, content));
    }

    /**
     * Sửa, hoặc kết thúc lần đang dừng.
     *
     * @throws BusinessException {@code DOWNTIME_INVALID}, {@code DOWNTIME_OVERLAP}, {@code DOWNTIME_CANCELLED}, {@code CONFLICT}, {@code
     *                           FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('maintenance.downtime:update')")
    @Transactional
    public Downtime update(UUID id, long expectedVersion, Downtime.Content content) {
        lock.acquire();
        Downtime downtime = forWrite(id, expectedVersion);
        ledger.requireValid(machineOf(downtime), content, id);
        downtime.change(content);
        return ledger.save(downtime);
    }

    /** @throws BusinessException {@code DOWNTIME_CANCELLED}, {@code CONFLICT}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('maintenance.downtime:update')")
    @Transactional
    public Downtime cancel(UUID id, long expectedVersion, String reason) {
        lock.acquire();
        Downtime downtime = forWrite(id, expectedVersion);
        downtime.cancel(reason, CurrentUser.require().userId(), clock.instant());
        return ledger.save(downtime);
    }

    private Downtime forWrite(UUID id, long expectedVersion) {
        Downtime downtime = find(id);
        requireScope("maintenance.downtime:update", machineOf(downtime));
        ETags.requireVersion(downtime, expectedVersion);
        if (downtime.getCancelledAt() != null) {
            throw new BusinessException(
                    MaintenanceErrorCode.DOWNTIME_CANCELLED, "Lần dừng này đã hủy; hãy ghi lần dừng mới.");
        }
        return downtime;
    }

    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(clock.getZone()).toInstant();
    }

    private void requireScope(String permission, Equipment machine) {
        masterData.requireWriteScope(permission, machine.getOrgUnitId(), "thiết bị " + machine.getCode());
    }

    private Equipment machineOf(Downtime downtime) {
        return equipment
                .findById(downtime.getEquipmentId())
                .orElseThrow(() -> new IllegalStateException("Mất thiết bị " + downtime.getEquipmentId()));
    }

    private Downtime find(UUID id) {
        return downtimes
                .findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lần dừng " + id));
    }
}
