package vn.mep.manufacturing.internal.station;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.hr.WorkShift;
import vn.mep.manufacturing.MachineStops;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.shopfloor.OperationReport;
import vn.mep.manufacturing.internal.shopfloor.OperationReportLine;
import vn.mep.manufacturing.internal.shopfloor.OperationReportService;
import vn.mep.manufacturing.internal.shopfloor.OperationReportService.LineInput;
import vn.mep.manufacturing.internal.shopfloor.OperationReportService.ReportContent;
import vn.mep.manufacturing.internal.shopfloor.StationEntryLinks;
import vn.mep.manufacturing.internal.station.StationHours.Span;
import vn.mep.manufacturing.internal.station.StationLabels.Labels;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Gom dòng việc của một ca thành phiếu báo công đoạn nháp và đối chiếu phiếu với trạm (thiết kế GĐ 5 lát 7 mục 7). Phiếu gom được là phiếu báo
 * bình thường: trình, duyệt, đảo và tiền khoán đi đường có sẵn của {@link OperationReportService}.
 */
@Service
public class StationReportService {

    private static final BigDecimal MINUTES_PER_HOUR = BigDecimal.valueOf(60);
    private static final long SECONDS_PER_MINUTE = 60;

    private final StationEntryRepository entries;
    private final StationEntryLinks links;
    private final StationLabels labels;
    private final OperationReportService reports;
    private final MachineStops stops;
    private final HrApi hr;
    private final MasterDataApi masterData;
    private final Clock clock;

    StationReportService(
            StationEntryRepository entries,
            StationEntryLinks links,
            StationLabels labels,
            OperationReportService reports,
            MachineStops stops,
            HrApi hr,
            MasterDataApi masterData,
            Clock clock) {
        this.entries = entries;
        this.links = links;
        this.labels = labels;
        this.reports = reports;
        this.stops = stops;
        this.hr = hr;
        this.masterData = masterData;
        this.clock = clock;
    }

    /** @param created phiếu mới; {@code false} là đã thay dòng của phiếu nháp */
    public record Gathered(OperationReport report, boolean created) {}

    /** Số của một người ở một công đoạn trong ca. */
    public record Totals(BigDecimal laborHours, BigDecimal machineHours, BigDecimal good, BigDecimal rejected) {

        boolean sameAs(Totals other) {
            return laborHours.compareTo(other.laborHours) == 0
                    && machineHours.compareTo(other.machineHours) == 0
                    && good.compareTo(other.good) == 0
                    && rejected.compareTo(other.rejected) == 0;
        }

        boolean empty() {
            return laborHours.signum() == 0
                    && machineHours.signum() == 0
                    && good.signum() == 0
                    && rejected.signum() == 0;
        }
    }

    /** Dòng phiếu và trạm không khớp; một bên trống là bên đó không có. */
    public record Difference(
            UUID employeeId,
            UUID operationId,
            @Nullable Totals report,
            @Nullable Totals station) {}

    /**
     * @param stationUsed ca này có dòng việc ở trạm; không thì phiếu gõ tay, không có gì để đối chiếu
     * @param adjusted    dòng do quản đốc sửa, bổ sung hay loại
     * @param unfinished  việc đang mở
     */
    public record Check(
            boolean stationUsed,
            List<Difference> differences,
            List<StationEntry> adjusted,
            List<StationEntry> unfinished,
            Labels labels) {}

    private record Key(UUID employeeId, UUID operationId) {}

    /**
     * Gom mọi dòng việc còn hiệu lực của phân xưởng, ngày, ca. Chưa có phiếu thì lập phiếu nháp; phiếu nháp của lần gom trước thì thay hết dòng.
     *
     * @param expectedVersion phiên bản của phiếu nháp đang có; bắt buộc khi gom lại
     * @throws BusinessException {@code REPORT_DUPLICATE}, {@code STATION_WORK_OPEN}, {@code REPORT_INVALID}, {@code ORDER_NOT_OPEN},
     *     {@code PRECONDITION_REQUIRED}, {@code CONFLICT}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public Gathered gather(UUID orgUnitId, LocalDate date, String shift, @Nullable Long expectedVersion) {
        masterData.requireWriteScope(
                "manufacturing.operation-report:create", orgUnitId, "phiếu báo công đoạn của phân xưởng này");
        links.lock();
        Optional<StationEntryLinks.EffectiveReport> existing = links.effective(orgUnitId, date, shift);
        existing.ifPresent(report -> requireReplaceable(report, expectedVersion));
        List<StationEntry> live = entries.ofShiftForUpdate(orgUnitId, date, shift);
        requireReady(live);
        String shiftCode = live.getFirst().getShiftCode();
        List<LineInput> lines = totals(live).entrySet().stream()
                .filter(entry -> !entry.getValue().empty())
                .map(entry -> new LineInput(
                        entry.getKey().operationId(),
                        entry.getKey().employeeId(),
                        entry.getValue().machineHours(),
                        entry.getValue().laborHours(),
                        entry.getValue().good(),
                        entry.getValue().rejected()))
                .toList();
        if (lines.isEmpty()) {
            throw nothing();
        }
        OperationReport report = existing.map(old -> reports.update(
                        old.id(),
                        Objects.requireNonNull(expectedVersion),
                        new ReportContent(orgUnitId, date, shiftCode, old.note(), lines)))
                .orElseGet(() ->
                        reports.create(new ReportContent(orgUnitId, date, shiftCode, "Gom từ trạm xưởng", lines)));
        links.attach(
                report.requireId(), live.stream().map(StationEntry::requireId).toList());
        return new Gathered(report, existing.isEmpty());
    }

    /** Đối chiếu một phiếu với các dòng việc của ca nó; phiếu đảo không có gì để đối chiếu. Chỉ báo, không chặn. */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:read')")
    @Transactional(readOnly = true)
    public Check check(UUID reportId) {
        OperationReport report = reports.get(reportId);
        List<StationEntry> all = report.isReversal()
                ? List.of()
                : entries.ofShift(report.getOrgUnitId(), report.getDocDate(), report.getShift()).stream()
                        .filter(entry ->
                                entry.getOperationReportId() == null || reportId.equals(entry.getOperationReportId()))
                        .toList();
        if (all.isEmpty()) {
            return new Check(false, List.of(), List.of(), List.of(), new Labels(Map.of(), Map.of(), Map.of()));
        }
        List<StationEntry> live =
                all.stream().filter(entry -> !entry.isVoided()).toList();
        Map<Key, Totals> atStation = totals(
                live.stream().filter(entry -> entry.getFinishedAt() != null).toList());
        Map<Key, Totals> onReport = report.sortedLines().stream()
                .collect(Collectors.toMap(
                        line -> new Key(line.getEmployeeId(), line.getOperationId()),
                        StationReportService::totals,
                        (a, b) -> a,
                        LinkedHashMap::new));
        Set<Key> keys = new LinkedHashSet<>(onReport.keySet());
        keys.addAll(atStation.keySet());
        List<Difference> differences = new ArrayList<>();
        for (Key key : keys) {
            Totals reported = onReport.get(key);
            Totals recorded = atStation.get(key);
            boolean same = reported == null
                    ? recorded == null || recorded.empty()
                    : recorded != null && reported.sameAs(recorded);
            if (!same) {
                differences.add(new Difference(key.employeeId(), key.operationId(), reported, recorded));
            }
        }
        return new Check(
                true,
                List.copyOf(differences),
                all.stream().filter(entry -> entry.getChangeReason() != null).toList(),
                live.stream().filter(entry -> entry.getFinishedAt() == null).toList(),
                labels(all, keys));
    }

    private Labels labels(List<StationEntry> all, Set<Key> keys) {
        Set<UUID> employees = new HashSet<>();
        Set<UUID> operations = new HashSet<>();
        Set<UUID> editors = new HashSet<>();
        keys.forEach(key -> {
            employees.add(key.employeeId());
            operations.add(key.operationId());
        });
        all.forEach(entry -> {
            employees.add(entry.getEmployeeId());
            operations.add(entry.getOperationId());
            UUID editor = entry.getChangedBy();
            if (editor != null) {
                editors.add(editor);
            }
        });
        return labels.of(employees, operations, editors);
    }

    private static void requireReplaceable(StationEntryLinks.EffectiveReport report, @Nullable Long expectedVersion) {
        if (report.status() != DocumentStatus.DRAFT || !report.gathered()) {
            throw new BusinessException(
                    ManufacturingErrorCode.REPORT_DUPLICATE,
                    "Ca này đã có phiếu báo " + (report.docNo() == null ? report.id() : report.docNo())
                            + (report.gathered()
                                    ? " đã trình: trả phiếu về nháp hoặc đảo phiếu rồi gom lại."
                                    : " gõ tay: xóa phiếu đó nếu còn nháp rồi gom lại."));
        }
        if (expectedVersion == null) {
            throw new BusinessException(
                    CommonErrorCode.PRECONDITION_REQUIRED,
                    "Ca này đã có phiếu nháp " + report.id()
                            + "; gửi If-Match với phiên bản của phiếu đó để thay các dòng.");
        }
    }

    private void requireReady(List<StationEntry> live) {
        if (live.isEmpty()) {
            throw nothing();
        }
        List<StationEntry> open =
                live.stream().filter(entry -> entry.getFinishedAt() == null).toList();
        Labels names = labels.of(live);
        if (!open.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.STATION_WORK_OPEN,
                    "Còn " + open.size() + " việc chưa kết thúc trong ca này.",
                    open.stream()
                            .map(entry -> new FieldViolation(
                                    "entries", names.text(entry.getEmployeeId(), entry.getOperationId()) + "."))
                            .toList());
        }
        List<FieldViolation> gone = names.employees().values().stream()
                .filter(employee -> !employee.active())
                .map(EmployeeInfo::code)
                .sorted()
                .map(code -> new FieldViolation("entries", "Nhân viên " + code + " đã nghỉ việc."))
                .toList();
        if (!gone.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.REPORT_INVALID,
                    "Phiếu báo chỉ nhận nhân viên đang làm việc; hãy nhờ nhân sự mở lại hồ sơ tới khi duyệt xong phiếu.",
                    gone);
        }
    }

    private static BusinessException nothing() {
        return new BusinessException(
                ManufacturingErrorCode.REPORT_INVALID, "Không có dòng việc nào ở trạm trong ca này để gom.");
    }

    /** Cộng theo người và công đoạn, theo thứ tự bắt đầu; phút cộng xong mới đổi ra giờ. */
    private Map<Key, Totals> totals(Collection<StationEntry> finished) {
        Map<UUID, StationHours.Minutes> minutes = minutes(finished);
        Map<Key, List<StationEntry>> groups = finished.stream()
                .sorted(Comparator.comparing(StationEntry::getStartedAt).thenComparing(StationEntry::requireId))
                .collect(Collectors.groupingBy(
                        entry -> new Key(entry.getEmployeeId(), entry.getOperationId()),
                        LinkedHashMap::new,
                        Collectors.toList()));
        Map<Key, Totals> totals = new LinkedHashMap<>();
        groups.forEach((key, group) -> {
            long labor = 0;
            long machine = 0;
            for (StationEntry entry : group) {
                StationHours.Minutes own = Objects.requireNonNull(minutes.get(entry.requireId()), "minutes");
                labor += own.labor();
                machine += own.machine();
            }
            totals.put(
                    key,
                    new Totals(
                            hours(labor),
                            hours(machine),
                            sum(group, StationEntry::getGoodQuantity),
                            sum(group, StationEntry::getRejectedQuantity)));
        });
        return totals;
    }

    private Map<UUID, StationHours.Minutes> minutes(Collection<StationEntry> finished) {
        if (finished.isEmpty()) {
            return Map.of();
        }
        Instant from = finished.stream()
                .map(StationEntry::getStartedAt)
                .min(Comparator.naturalOrder())
                .orElseThrow();
        Instant to = finished.stream()
                .map(entry -> Objects.requireNonNull(entry.getFinishedAt(), "finishedAt"))
                .max(Comparator.naturalOrder())
                .orElseThrow();
        Set<UUID> machines = finished.stream()
                .map(StationEntry::getEquipmentId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        // Máy có thể còn chạy việc của ca khác, bắt đầu trước hoặc gối sang ca này.
        Map<UUID, StationEntry> all = new HashMap<>();
        finished.forEach(entry -> all.put(entry.requireId(), entry));
        if (!machines.isEmpty()) {
            entries.onMachines(machines, from, to).forEach(entry -> all.putIfAbsent(entry.requireId(), entry));
        }
        Map<UUID, WorkShift> shifts =
                hr
                        .workShifts(all.values().stream()
                                .map(StationEntry::getShiftId)
                                .collect(Collectors.toSet()))
                        .stream()
                        .collect(Collectors.toMap(WorkShift::id, Function.identity()));
        Map<UUID, List<Span>> stopped = stops.between(machines, from, to).stream()
                .collect(Collectors.groupingBy(
                        MachineStops.StopTime::equipmentId,
                        Collectors.mapping(
                                stop -> new Span(minute(stop.startedAt()), minute(orNow(stop.endedAt()))),
                                Collectors.toList())));
        return StationHours.of(
                all.values().stream()
                        .map(entry -> new StationHours.Work(
                                entry.requireId(),
                                entry.getEquipmentId(),
                                new Span(minute(entry.getStartedAt()), minute(orNow(entry.getFinishedAt()))),
                                pause(entry, shifts.get(entry.getShiftId()))))
                        .toList(),
                stopped);
    }

    private @Nullable Span pause(StationEntry entry, @Nullable WorkShift shift) {
        Integer start = shift == null ? null : shift.breakStartMinute();
        if (shift == null || start == null) {
            return null;
        }
        long from = minute(entry.getWorkDate().atStartOfDay(clock.getZone()).toInstant()) + start;
        return new Span(from, from + shift.breakMinutes());
    }

    private Instant orNow(@Nullable Instant at) {
        return at == null ? clock.instant() : at;
    }

    private static long minute(Instant at) {
        return Math.floorDiv(at.getEpochSecond(), SECONDS_PER_MINUTE);
    }

    private static BigDecimal hours(long minutes) {
        return Amounts.divide(BigDecimal.valueOf(minutes), MINUTES_PER_HOUR, Amounts.QUANTITY_SCALE);
    }

    private static BigDecimal sum(List<StationEntry> group, Function<StationEntry, BigDecimal> value) {
        return group.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Totals totals(OperationReportLine line) {
        return new Totals(
                line.getLaborHours(), line.getMachineHours(), line.getGoodQuantity(), line.getRejectedQuantity());
    }
}
