package vn.mep.manufacturing.internal.station;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.manufacturing.MachineAvailability;
import vn.mep.manufacturing.MachineAvailability.Machine;
import vn.mep.manufacturing.MachineStops;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.station.StationQueue.QueuedOperation;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;

/**
 * Việc ở trạm (XU-2, XU-3, thiết kế GĐ 5 lát 7 mục 5 và 6): xem việc đang chờ ({@code manufacturing.station-work:read}), bắt đầu, kết thúc và
 * sửa số của chính mình ({@code :create}). Giờ luôn là giờ máy chủ. Vượt số lượng thì cảnh báo, không từ chối: chặn thật nằm ở lúc duyệt phiếu
 * báo công đoạn.
 */
@Service
public class StationWorkService {

    static final String TOPIC = "mfg.station_entry";

    private static final Duration RECENT = Duration.ofHours(24);

    private final StationSessions sessions;
    private final StationEntryRepository entries;
    private final StationQueue queue;
    private final StationEntryRules rules;
    private final MachineAvailability availability;
    private final MachineStops stops;
    private final HrApi hr;
    private final PlatformApi platform;
    private final Clock clock;

    StationWorkService(
            StationSessions sessions,
            StationEntryRepository entries,
            StationQueue queue,
            StationEntryRules rules,
            MachineAvailability availability,
            MachineStops stops,
            HrApi hr,
            PlatformApi platform,
            Clock clock) {
        this.sessions = sessions;
        this.entries = entries;
        this.queue = queue;
        this.rules = rules;
        this.availability = availability;
        this.stops = stops;
        this.hr = hr;
        this.platform = platform;
        this.clock = clock;
    }

    /** @param warnings chỗ mà phiếu báo sẽ bị chặn nếu giữ nguyên số này */
    public record Recorded(StationEntry entry, List<String> warnings) {}

    /** Công đoạn còn việc hoặc đang có người làm của trung tâm, theo lịch xưởng rồi theo hạn của lệnh. */
    @PreAuthorize("hasAuthority('manufacturing.station-work:read')")
    @Transactional(readOnly = true)
    public List<QueuedOperation> operations() {
        return queue.of(sessions.current().getWorkCenterId());
    }

    /** Máy đang dùng của trung tâm; trống khi trung tâm chưa khai máy. */
    @PreAuthorize("hasAuthority('manufacturing.station-work:read')")
    @Transactional(readOnly = true)
    public List<Machine> machines() {
        return availability.machines(Set.of(sessions.current().getWorkCenterId()));
    }

    /** Việc đang mở và việc trong 24 giờ qua của công nhân ở trạm này, mới nhất trước. */
    @PreAuthorize("hasAuthority('manufacturing.station-work:create')")
    @Transactional(readOnly = true)
    public List<StationEntry> own(UUID sessionId) {
        StationSessions.Active active = sessions.view(sessionId);
        return entries.recentOf(
                active.station().requireId(),
                active.session().getEmployeeId(),
                clock.instant().minus(RECENT));
    }

    /**
     * Bắt đầu một việc.
     *
     * @throws BusinessException {@code STATION_SESSION_ENDED}, {@code STATION_PIN_CHANGE_REQUIRED}, {@code STATION_WORK_OPEN},
     *     {@code STATION_ENTRY_INVALID}, {@code ORDER_NOT_OPEN}
     */
    @PreAuthorize("hasAuthority('manufacturing.station-work:create')")
    @Transactional
    public StationEntry start(UUID sessionId, UUID operationId, @Nullable UUID equipmentId) {
        StationSessions.Active active = sessions.requireWorking(sessionId);
        UUID employeeId = active.session().getEmployeeId();
        rules.lockWorker(employeeId);
        if (hr.employee(employeeId).filter(EmployeeInfo::active).isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.STATION_SESSION_ENDED, "Nhân viên không còn làm việc. Hãy hỏi nhân sự.");
        }
        entries.openOf(employeeId).ifPresent(open -> {
            throw new BusinessException(
                    ManufacturingErrorCode.STATION_WORK_OPEN,
                    "Bạn còn một việc chưa kết thúc" + where(open, active.station()) + ". Kết thúc việc đó trước.");
        });
        UUID centerId = active.station().getWorkCenterId();
        if (rules.centerOf(operationId).filter(centerId::equals).isEmpty()) {
            throw StationEntryRules.invalid(
                    "operationId", "Công đoạn không có hoặc không làm ở trung tâm của trạm này.");
        }
        rules.openOperation(operationId);
        Machine machine = rules.machine(centerId, equipmentId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        return saved(new StationEntry(
                active.station(), employeeId, operationId, machine, now, rules.shiftAt(centerId, now)));
    }

    /**
     * Kết thúc việc của chính mình; 0 đạt, 0 hỏng là chỉ tính giờ.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code STATION_ENTRY_STATE}, lỗi của phiên
     */
    @PreAuthorize("hasAuthority('manufacturing.station-work:create')")
    @Transactional
    public Recorded finish(UUID sessionId, UUID entryId, BigDecimal good, BigDecimal rejected) {
        StationEntry entry = ownEntry(sessionId, entryId);
        if (entry.getFinishedAt() != null || entry.isVoided()) {
            throw new BusinessException(
                    ManufacturingErrorCode.STATION_ENTRY_STATE, "Việc này đã kết thúc hoặc đã bị quản đốc loại.");
        }
        entry.finish(clock.instant().truncatedTo(ChronoUnit.MINUTES), good, rejected);
        return recorded(entry);
    }

    /** Sửa số của việc đã kết thúc. @throws BusinessException như {@link #finish}, và {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.station-work:create')")
    @Transactional
    public Recorded correct(UUID sessionId, UUID entryId, long expectedVersion, BigDecimal good, BigDecimal rejected) {
        StationEntry entry = ownEntry(sessionId, entryId);
        ETags.requireVersion(entry, expectedVersion);
        if (entry.getFinishedAt() == null) {
            throw new BusinessException(
                    ManufacturingErrorCode.STATION_ENTRY_STATE, "Việc này chưa kết thúc nên chưa có số để sửa.");
        }
        if (entry.getChangeReason() != null || entry.getOperationReportId() != null) {
            throw new BusinessException(
                    ManufacturingErrorCode.STATION_ENTRY_STATE,
                    "Quản đốc đã sửa hoặc đã gom việc này vào phiếu báo; hãy nhờ quản đốc sửa.");
        }
        entry.count(good, rejected);
        return recorded(entry);
    }

    /**
     * Báo máy của trung tâm dừng từ bây giờ. Trạm không có quyền ở {@code /api/downtimes}: cổng chỉ nhận máy của trung tâm này.
     *
     * @throws BusinessException {@code STATION_ENTRY_INVALID}, {@code MEP-MNT-DOWNTIME-OVERLAP}, lỗi của phiên
     */
    @PreAuthorize("hasAuthority('manufacturing.station-work:create')")
    @Transactional
    public Machine stopMachine(
            UUID sessionId, UUID equipmentId, MachineStops.MachineStopReason reason, @Nullable String note) {
        StationSessions.Active active = sessions.requireWorking(sessionId);
        UUID centerId = active.station().getWorkCenterId();
        rules.machine(centerId, equipmentId);
        if (reason == MachineStops.MachineStopReason.OTHER && note == null) {
            throw StationEntryRules.invalid("note", "Lý do khác thì phải ghi chú.");
        }
        stops.stop(equipmentId, reason, who(active) + (note == null ? "." : ": " + note));
        return Objects.requireNonNull(rules.machine(centerId, equipmentId));
    }

    /** Báo máy chạy lại. @throws BusinessException {@code STATION_ENTRY_INVALID}, {@code MEP-MNT-DOWNTIME-INVALID}, lỗi của phiên */
    @PreAuthorize("hasAuthority('manufacturing.station-work:create')")
    @Transactional
    public Machine resumeMachine(UUID sessionId, UUID equipmentId) {
        StationSessions.Active active = sessions.requireWorking(sessionId);
        UUID centerId = active.station().getWorkCenterId();
        rules.machine(centerId, equipmentId);
        stops.resume(equipmentId, "Chạy lại: " + who(active) + ".");
        return Objects.requireNonNull(rules.machine(centerId, equipmentId));
    }

    private String who(StationSessions.Active active) {
        return "trạm " + active.station().getCode()
                + hr.employee(active.session().getEmployeeId())
                        .map(employee -> ", " + employee.code())
                        .orElse("");
    }

    private Recorded recorded(StationEntry entry) {
        StationEntry saved = saved(entry);
        return new Recorded(saved, queue.warnings(saved.getOperationId()));
    }

    /** Dòng phiên bị khóa trước nên hai lần bấm cùng lúc của một phiên xếp hàng. */
    private StationEntry ownEntry(UUID sessionId, UUID entryId) {
        StationSessions.Active active = sessions.requireWorking(sessionId);
        return entries.findForUpdate(entryId)
                .filter(entry -> entry.getEmployeeId().equals(active.session().getEmployeeId())
                        && active.station().requireId().equals(entry.getStationId()))
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không có việc " + entryId + " của bạn ở trạm này."));
    }

    private static String where(StationEntry open, Station station) {
        return station.requireId().equals(open.getStationId()) ? "" : " ở trạm khác";
    }

    private StationEntry saved(StationEntry entry) {
        StationEntry saved = entries.saveAndFlush(entry);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }
}
