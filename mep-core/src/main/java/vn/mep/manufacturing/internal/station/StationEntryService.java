package vn.mep.manufacturing.internal.station;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.manufacturing.MachineAvailability.Machine;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.order.OperationOutput;
import vn.mep.manufacturing.internal.shopfloor.StationEntryLinks;
import vn.mep.manufacturing.internal.workcenter.CenterCalendar.WorkedShift;
import vn.mep.manufacturing.internal.workcenter.WorkCenter;
import vn.mep.manufacturing.internal.workcenter.WorkCenterRepository;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Quản đốc xem, sửa, bổ sung và loại dòng việc ở trạm (thiết kế GĐ 5 lát 7 mục 7), quyền {@code manufacturing.operation-report:read|create} theo
 * phạm vi phân xưởng. Mỗi lần đổi cần lý do; số công nhân đã bấm được giữ lại. Dòng đã vào phiếu đang chờ duyệt hoặc đã ghi sổ thì khóa.
 */
@Service
public class StationEntryService {

    private static final String CREATE = "manufacturing.operation-report:create";
    private static final UUID NONE = new UUID(0, 0);
    private static final long MAX_HOURS = 24;
    private static final int MAX_DAYS = 366;
    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");

    private final StationEntryRepository entries;
    private final StationEntryRules rules;
    private final StationEntryLinks links;
    private final WorkCenterRepository centers;
    private final HrApi hr;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final Clock clock;

    StationEntryService(
            StationEntryRepository entries,
            StationEntryRules rules,
            StationEntryLinks links,
            WorkCenterRepository centers,
            HrApi hr,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock) {
        this.entries = entries;
        this.rules = rules;
        this.links = links;
        this.centers = centers;
        this.hr = hr;
        this.masterData = masterData;
        this.platform = platform;
        this.clock = clock;
    }

    /** @param shift mã ca; trống là mọi ca */
    public record Filter(
            UUID orgUnitId,
            LocalDate from,
            LocalDate to,
            @Nullable String shift,
            boolean unreported,
            boolean unfinished) {}

    /** Giờ và số lượng do quản đốc nhập; giờ bỏ phần giây. */
    public record Correction(Instant startedAt, Instant finishedAt, BigDecimal good, BigDecimal rejected) {}

    /** Dòng bổ sung khi trạm hỏng. */
    public record Addition(
            UUID employeeId, UUID operationId, @Nullable UUID equipmentId, Correction work) {}

    @PreAuthorize("hasAuthority('manufacturing.operation-report:read')")
    @Transactional(readOnly = true)
    public Page<StationEntry> page(Filter filter, Pageable pageable) {
        if (filter.from().isAfter(filter.to()) || ChronoUnit.DAYS.between(filter.from(), filter.to()) >= MAX_DAYS) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Trước hoặc bằng ngày cuối, cách tối đa 366 ngày.")));
        }
        return entries.page(
                filter.orgUnitId(),
                filter.from(),
                filter.to(),
                filter.shift(),
                filter.unreported(),
                filter.unfinished(),
                pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.operation-report:read')")
    @Transactional(readOnly = true)
    public StationEntry get(UUID id) {
        return entries.findById(id).orElseThrow(() -> notFound(id));
    }

    /** @throws BusinessException {@code STATION_ENTRY_INVALID}, {@code ORDER_NOT_OPEN}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public StationEntry add(Addition addition, String reason) {
        UUID centerId = rules.centerOf(addition.operationId())
                .orElseThrow(() -> StationEntryRules.invalid("operationId", "Không có công đoạn này trên lệnh nào."));
        requireScope(centerId);
        links.lock();
        rules.lockWorker(addition.employeeId());
        OperationOutput.Operation operation = rules.openOperation(addition.operationId());
        if (hr.employee(addition.employeeId()).filter(EmployeeInfo::active).isEmpty()) {
            throw StationEntryRules.invalid("employeeId", "Nhân viên không có hoặc đã nghỉ việc.");
        }
        StationEntry.Content content = content(addition.work());
        requireFree(addition.employeeId(), NONE, content);
        Machine machine = rules.machine(centerId, addition.equipmentId());
        return saved(new StationEntry(
                centerId,
                addition.employeeId(),
                operation.id(),
                machine,
                content,
                rules.shiftAt(centerId, content.startedAt()),
                CurrentUser.require().userId(),
                reason));
    }

    /**
     * Sửa giờ, số lượng, hoặc kết thúc hộ việc công nhân bỏ quên. Đổi sang ca khác thì dòng rời phiếu nháp của ca cũ.
     *
     * @throws BusinessException {@code STATION_ENTRY_INVALID}, {@code STATION_ENTRY_STATE}, {@code CONFLICT}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public StationEntry correct(UUID id, long expectedVersion, Correction correction, String reason) {
        StationEntry entry = forWrite(id, expectedVersion);
        StationEntry.Content content = content(correction);
        requireFree(entry.getEmployeeId(), id, content);
        WorkedShift shift = rules.shiftAt(entry.getWorkCenterId(), content.startedAt());
        boolean moved = !shift.date().equals(entry.getWorkDate())
                || !shift.shift().code().equalsIgnoreCase(entry.getShiftCode());
        entry.correct(content, shift, CurrentUser.require().userId(), reason);
        StationEntry saved = saved(entry);
        if (moved && entry.getOperationReportId() != null) {
            links.detach(id);
            saved.leaveReport();
        }
        return saved;
    }

    /** Loại dòng sai; dòng ở lại để tra cứu nhưng không vào phiếu nào. @throws BusinessException như {@link #correct} */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public StationEntry discard(UUID id, long expectedVersion, String reason) {
        StationEntry entry = forWrite(id, expectedVersion);
        entry.voidBy(CurrentUser.require().userId(), reason, clock.instant());
        return saved(entry);
    }

    private StationEntry forWrite(UUID id, long expectedVersion) {
        // Cùng khóa với lần gom, xóa phiếu và ghi sổ phiếu đảo: hai bên khóa phiếu và dòng việc theo thứ tự khác nhau.
        links.lock();
        rules.lockWorker(entries.employeeOf(id).orElseThrow(() -> notFound(id)));
        StationEntry entry = entries.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(entry.getWorkCenterId());
        ETags.requireVersion(entry, expectedVersion);
        if (entry.isVoided()) {
            throw state("Dòng việc này đã bị loại.");
        }
        UUID reportId = entry.getOperationReportId();
        if (reportId != null && links.statusForShare(reportId) != DocumentStatus.DRAFT) {
            throw state("Dòng việc đã nằm trên phiếu báo đã trình: trả phiếu về nháp hoặc đảo phiếu rồi mới sửa được.");
        }
        return entry;
    }

    private StationEntry.Content content(Correction correction) {
        Instant start = correction.startedAt().truncatedTo(ChronoUnit.MINUTES);
        Instant end = correction.finishedAt().truncatedTo(ChronoUnit.MINUTES);
        List<FieldViolation> violations = new ArrayList<>();
        if (end.isBefore(start)) {
            violations.add(new FieldViolation("finishedAt", "Không được trước giờ bắt đầu."));
        } else if (Duration.between(start, end).compareTo(Duration.ofHours(MAX_HOURS)) > 0) {
            violations.add(new FieldViolation("finishedAt", "Một việc dài tối đa 24 giờ."));
        }
        if (end.isAfter(clock.instant())) {
            violations.add(new FieldViolation("finishedAt", "Giờ kết thúc chưa tới."));
        }
        if (!violations.isEmpty()) {
            throw StationEntryRules.invalid(violations);
        }
        return new StationEntry.Content(start, end, correction.good(), correction.rejected());
    }

    /** Một người không làm hai việc cùng lúc (TK-105), nếu không giờ công bị tính hai lần. */
    private void requireFree(UUID employeeId, UUID exceptId, StationEntry.Content content) {
        entries.overlapping(employeeId, exceptId, content.startedAt(), content.finishedAt()).stream()
                .findFirst()
                .ifPresent(other -> {
                    Instant end = other.getFinishedAt();
                    throw StationEntryRules.invalid(
                            "startedAt",
                            "Người này đã có việc khác từ " + moment(other.getStartedAt())
                                    + (end == null ? " chưa kết thúc." : " đến " + moment(end) + "."));
                });
    }

    private String moment(Instant at) {
        return MOMENT.format(at.atZone(clock.getZone()));
    }

    private void requireScope(UUID centerId) {
        WorkCenter center = centers.findById(centerId)
                .orElseThrow(() -> new IllegalStateException("Mất trung tâm công việc " + centerId));
        masterData.requireWriteScope(CREATE, center.getOrgUnitId(), "dòng việc ở trạm của phân xưởng này");
    }

    private StationEntry saved(StationEntry entry) {
        StationEntry saved = entries.saveAndFlush(entry);
        platform.notifyChange(StationWorkService.TOPIC, saved.requireId());
        return saved;
    }

    private static BusinessException state(String message) {
        return new BusinessException(ManufacturingErrorCode.STATION_ENTRY_STATE, message);
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy dòng việc " + id);
    }
}
