package vn.mep.maintenance.internal.downtime;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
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
import vn.mep.platform.PlatformApi;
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

    static final String TOPIC = "mnt.downtime";

    private static final int MAX_SUGGESTION_DAYS = 366;
    private static final UUID NONE = new UUID(0, 0);
    private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);

    /** Thay cho "chưa kết thúc" và "không lọc ngày cuối" trong câu truy vấn. */
    private static final Instant FAR_FUTURE = Instant.parse("9999-12-31T00:00:00Z");

    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");

    private final DowntimeRepository downtimes;
    private final EquipmentRepository equipment;
    private final MaintenanceLock lock;
    private final MasterDataApi masterData;
    private final ManufacturingApi manufacturing;
    private final PlatformApi platform;
    private final Clock clock;

    DowntimeService(
            DowntimeRepository downtimes,
            EquipmentRepository equipment,
            MaintenanceLock lock,
            MasterDataApi masterData,
            ManufacturingApi manufacturing,
            PlatformApi platform,
            Clock clock) {
        this.downtimes = downtimes;
        this.equipment = equipment;
        this.lock = lock;
        this.masterData = masterData;
        this.manufacturing = manufacturing;
        this.platform = platform;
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
                to == null ? FAR_FUTURE : startOf(to.plusDays(1)),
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
            throw invalid(List.of(new FieldViolation("to", "Phải sau giờ bắt đầu và cách tối đa 366 ngày.")));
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
                .orElseThrow(() ->
                        invalid(List.of(new FieldViolation("equipmentId", "Thiết bị không có hoặc đã ngừng dùng."))));
        requireScope("maintenance.downtime:create", machine);
        requireValid(machine, content, NONE);
        return saved(new Downtime(machine, content));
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
        requireValid(machineOf(downtime), content, id);
        downtime.change(content);
        return saved(downtime);
    }

    /** @throws BusinessException {@code DOWNTIME_CANCELLED}, {@code CONFLICT}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('maintenance.downtime:update')")
    @Transactional
    public Downtime cancel(UUID id, long expectedVersion, String reason) {
        lock.acquire();
        Downtime downtime = forWrite(id, expectedVersion);
        downtime.cancel(reason, CurrentUser.require().userId(), clock.instant());
        return saved(downtime);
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

    private void requireValid(Equipment machine, Downtime.Content content, UUID id) {
        List<FieldViolation> violations = violations(machine, content);
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        Instant end = content.endedAt();
        downtimes
                .overlapping(machine.requireId(), id, content.startedAt(), end == null ? FAR_FUTURE : end, Limit.of(1))
                .stream()
                .findFirst()
                .ifPresent(other -> {
                    throw new BusinessException(
                            MaintenanceErrorCode.DOWNTIME_OVERLAP,
                            "Thiết bị " + machine.getCode() + " đã có lần dừng từ " + moment(other.getStartedAt())
                                    + (other.getEndedAt() == null
                                            ? " chưa kết thúc."
                                            : " đến " + moment(other.getEndedAt()) + "."));
                });
    }

    private List<FieldViolation> violations(Equipment machine, Downtime.Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        Instant now = clock.instant();
        Instant start = content.startedAt();
        Instant end = content.endedAt();
        BigDecimal lost = content.lostHours();
        if (start.isAfter(now)) {
            violations.add(new FieldViolation("startedAt", "Giờ bắt đầu chưa tới."));
        }
        if (end == null) {
            if (lost != null) {
                violations.add(new FieldViolation("lostHours", "Chỉ nhập giờ mất khi máy đã chạy lại."));
            }
            if (machine.getStatus() != UsageStatus.ACTIVE) {
                violations.add(
                        new FieldViolation("endedAt", "Thiết bị đã ngừng dùng nên lần dừng phải có giờ kết thúc."));
            }
        } else if (!end.isAfter(start)) {
            violations.add(new FieldViolation("endedAt", "Giờ kết thúc phải sau giờ bắt đầu."));
        } else {
            if (end.isAfter(now)) {
                violations.add(new FieldViolation("endedAt", "Giờ kết thúc chưa tới."));
            }
            if (lost == null) {
                violations.add(new FieldViolation("lostHours", "Phải nhập giờ mất sản xuất, có thể là 0."));
            } else if (lost.multiply(SECONDS_PER_HOUR)
                            .compareTo(BigDecimal.valueOf(
                                    Duration.between(start, end).toSeconds()))
                    > 0) {
                violations.add(new FieldViolation("lostHours", "Giờ mất không được quá số giờ đồng hồ của lần dừng."));
            }
        }
        Instant expected = content.expectedEndAt();
        if (expected != null && !expected.isAfter(start)) {
            violations.add(new FieldViolation("expectedEndAt", "Giờ dự kiến chạy lại phải sau giờ bắt đầu dừng."));
        }
        if (content.reason() == DowntimeReason.OTHER && content.note() == null) {
            violations.add(new FieldViolation("note", "Lý do khác thì phải ghi chú."));
        }
        return violations;
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                MaintenanceErrorCode.DOWNTIME_INVALID, "Lần dừng máy có " + violations.size() + " lỗi.", violations);
    }

    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(clock.getZone()).toInstant();
    }

    private String moment(Instant at) {
        return MOMENT.format(at.atZone(clock.getZone()));
    }

    private void requireScope(String permission, Equipment machine) {
        masterData.requireWriteScope(permission, machine.getOrgUnitId(), "thiết bị " + machine.getCode());
    }

    private Equipment machineOf(Downtime downtime) {
        return equipment
                .findById(downtime.getEquipmentId())
                .orElseThrow(() -> new IllegalStateException("Mất thiết bị " + downtime.getEquipmentId()));
    }

    private Downtime saved(Downtime changed) {
        Downtime saved = downtimes.saveAndFlush(changed);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private Downtime find(UUID id) {
        return downtimes
                .findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lần dừng " + id));
    }
}
