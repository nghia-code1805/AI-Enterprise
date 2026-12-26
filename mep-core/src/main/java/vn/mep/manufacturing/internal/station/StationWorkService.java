package vn.mep.manufacturing.internal.station;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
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
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.manufacturing.internal.order.OperationOutput;
import vn.mep.manufacturing.internal.station.StationQueue.QueuedOperation;
import vn.mep.manufacturing.internal.workcenter.CenterCalendar.WorkedShift;
import vn.mep.manufacturing.internal.workcenter.CenterCalendars;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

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
    private final OperationOutput output;
    private final CenterCalendars calendars;
    private final MachineAvailability availability;
    private final HrApi hr;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    StationWorkService(
            StationSessions sessions,
            StationEntryRepository entries,
            StationQueue queue,
            OperationOutput output,
            CenterCalendars calendars,
            MachineAvailability availability,
            HrApi hr,
            ManufacturingLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.sessions = sessions;
        this.entries = entries;
        this.queue = queue;
        this.output = output;
        this.calendars = calendars;
        this.availability = availability;
        this.hr = hr;
        this.locks = locks;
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
        // Một người có thể mở phiên ở hai trạm cùng lúc.
        locks.lock(TOPIC + "/" + employeeId);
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
        requireStartable(operationId, centerId);
        Machine machine = machine(centerId, equipmentId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        return saved(new StationEntry(active.station(), employeeId, operationId, machine, now, shiftAt(centerId, now)));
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
        if (entry.getFinishedAt() != null) {
            throw new BusinessException(ManufacturingErrorCode.STATION_ENTRY_STATE, "Việc này đã kết thúc.");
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
        entry.count(good, rejected);
        return recorded(entry);
    }

    private Recorded recorded(StationEntry entry) {
        StationEntry saved = saved(entry);
        return new Recorded(saved, queue.warnings(saved.getOperationId()));
    }

    /** Dòng phiên bị khóa trước nên hai lần bấm cùng lúc của một phiên xếp hàng. */
    private StationEntry ownEntry(UUID sessionId, UUID entryId) {
        StationSessions.Active active = sessions.requireWorking(sessionId);
        return entries.findById(entryId)
                .filter(entry -> entry.getEmployeeId().equals(active.session().getEmployeeId())
                        && entry.getStationId().equals(active.station().requireId()))
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không có việc " + entryId + " của bạn ở trạm này."));
    }

    private void requireStartable(UUID operationId, UUID centerId) {
        UUID orderId = queue.orderOf(operationId, centerId)
                .orElseThrow(
                        () -> invalid("operationId", "Công đoạn không có hoặc không làm ở trung tâm của trạm này."));
        // Khóa đầu lệnh: lần đóng lệnh đang chạy phải xong trước rồi mới đọc trạng thái.
        output.lock(Set.of(orderId));
        OperationOutput.Operation operation =
                output.operations(Set.of(operationId)).get(operationId);
        if (operation == null || !operation.open()) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_NOT_OPEN, "Lệnh sản xuất chưa duyệt hoặc đã đóng.");
        }
    }

    private @Nullable Machine machine(UUID centerId, @Nullable UUID equipmentId) {
        List<Machine> machines = availability.machines(Set.of(centerId));
        if (equipmentId == null) {
            if (!machines.isEmpty()) {
                throw invalid("equipmentId", "Hãy chọn máy.");
            }
            return null;
        }
        return machines.stream()
                .filter(machine -> machine.id().equals(equipmentId))
                .findFirst()
                .orElseThrow(() -> invalid("equipmentId", "Máy không thuộc trung tâm này hoặc đã ngừng dùng."));
    }

    private WorkedShift shiftAt(UUID centerId, Instant at) {
        LocalDateTime local = LocalDateTime.ofInstant(at, clock.getZone());
        LocalDate date = local.toLocalDate();
        return calendars
                .of(centerId, date.minusDays(1), date.plusDays(1))
                .flatMap(calendar -> calendar.shiftAt(local))
                .orElseThrow(() ->
                        invalid("operationId", "Không xác định được ca làm việc; hãy báo quản đốc khai lại năng lực."));
    }

    private static String where(StationEntry open, Station station) {
        return open.getStationId().equals(station.requireId()) ? "" : " ở trạm khác";
    }

    private StationEntry saved(StationEntry entry) {
        StationEntry saved = entries.saveAndFlush(entry);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                ManufacturingErrorCode.STATION_ENTRY_INVALID,
                "Chưa ghi được việc.",
                List.of(new FieldViolation(field, message)));
    }
}
