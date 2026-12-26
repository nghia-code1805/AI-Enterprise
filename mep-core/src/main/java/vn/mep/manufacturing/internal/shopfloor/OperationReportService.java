package vn.mep.manufacturing.internal.shopfloor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.manufacturing.internal.order.OperationOutput;
import vn.mep.manufacturing.internal.order.OperationOutput.Delta;
import vn.mep.manufacturing.internal.order.OperationOutput.Operation;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.StockDateGuard;

/**
 * Phiếu báo công đoạn (thiết kế GĐ 3 mục 6, ADR 0054): lập, sửa, xóa nháp, trình, đảo ({@code manufacturing.operation-report:create}), duyệt và
 * trả về ({@code :approve}), xem ({@code :read}). Thao tác ghi kiểm phạm vi đơn vị theo phân xưởng của phiếu.
 * <ul>
 *   <li><b>Lập, sửa, trình:</b> lệnh đang mở, công đoạn làm ở phân xưởng của phiếu, nhân viên đang làm việc. Chưa kiểm sản lượng: phiếu của công
 *       đoạn sau trình được trong lúc phiếu của công đoạn trước còn chờ duyệt.</li>
 *   <li><b>Mỗi lần duyệt:</b> khóa các lệnh rồi kiểm lại, kể cả sản lượng lũy kế ({@link OperationOutput#problems}). Đủ cấp thì cộng số đạt,
 *       số hỏng vào công đoạn của lệnh và {@code POSTED} trong cùng transaction.</li>
 *   <li><b>Đảo:</b> phiếu đảo mang đúng dòng của phiếu gốc và trừ lại; bị chặn khi công đoạn sau hoặc số đã nhập kho đã dùng tới phần đó, hoặc
 *       lệnh đã đóng. Duyệt phiếu đảo cần đăng nhập hai lớp (ADR 0023).</li>
 *   <li><b>Tháng đã chốt lương:</b> trình, duyệt, lập phiếu đảo đều bị từ chối khi người trên phiếu có bảng lương đã duyệt của tháng đó (ADR 0058).</li>
 * </ul>
 */
@Service
public class OperationReportService {

    static final String TOPIC = "mfg.operation_report";

    private static final String CREATE = "manufacturing.operation-report:create";
    private static final String APPROVE = "manufacturing.operation-report:approve";

    private final OperationReportRepository reports;
    private final OperationOutput output;
    private final ManufacturingLocks locks;
    private final DocumentLifecycle lifecycle;
    private final HrApi hr;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final StepUp stepUp;
    private final Clock clock;
    private final StockDateGuard dates;
    private final StationEntryLinks stationEntries;

    OperationReportService(
            OperationReportRepository reports,
            OperationOutput output,
            ManufacturingLocks locks,
            DocumentLifecycle lifecycle,
            HrApi hr,
            MasterDataApi masterData,
            PlatformApi platform,
            StepUp stepUp,
            Clock clock,
            StockDateGuard dates,
            StationEntryLinks stationEntries) {
        this.reports = reports;
        this.output = output;
        this.locks = locks;
        this.lifecycle = lifecycle;
        this.hr = hr;
        this.masterData = masterData;
        this.platform = platform;
        this.stepUp = stepUp;
        this.clock = clock;
        this.dates = dates;
        this.stationEntries = stationEntries;
    }

    /** Một dòng do người lập nhập; đơn giá khoán chép từ công đoạn. */
    public record LineInput(
            UUID operationId,
            UUID employeeId,
            BigDecimal machineHours,
            BigDecimal laborHours,
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity) {}

    /** Nội dung phiếu khi lập hoặc sửa. */
    public record ReportContent(
            UUID orgUnitId,
            LocalDate docDate,
            String shift,
            @Nullable String note,
            List<LineInput> lines) {}

    @PreAuthorize("hasAuthority('manufacturing.operation-report:read')")
    @Transactional(readOnly = true)
    public Page<OperationReport> page(
            LocalDate from, LocalDate to, @Nullable DocumentStatus status, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return status == null
                ? reports.findByDocDateBetween(from, to, pageable)
                : reports.findByDocDateBetweenAndStatus(from, to, status, pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.operation-report:read')")
    @Transactional(readOnly = true)
    public OperationReport get(UUID id) {
        return loaded(find(id));
    }

    /** @throws BusinessException {@code REPORT_INVALID}, {@code REPORT_DUPLICATE}, {@code ORDER_NOT_OPEN}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public OperationReport create(ReportContent content) {
        requireScope(CREATE, content.orgUnitId());
        List<OperationReportLine.Content> lines = resolve(content);
        requireOnlyReport(content, null);
        return saved(new OperationReport(header(content), lines));
    }

    /**
     * Sửa phiếu nháp, thay cả nội dung. Phiếu đảo không sửa được.
     *
     * @throws BusinessException như {@link #create}; {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public OperationReport update(UUID id, long expectedVersion, ReportContent content) {
        // Trước khóa dòng của phiếu, cùng thứ tự với lần gom từ trạm.
        stationEntries.lock();
        OperationReport report = reports.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(report, expectedVersion + 1);
        requireDraft(report);
        if (report.isReversal()) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        requireScope(CREATE, report.getOrgUnitId());
        requireScope(CREATE, content.orgUnitId());
        requireSameShiftWhenGathered(report, content);
        List<OperationReportLine.Content> lines = resolve(content);
        requireOnlyReport(content, id);
        report.change(header(content), lines);
        return saved(report);
    }

    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        stationEntries.lock();
        OperationReport report = find(id);
        ETags.requireVersion(report, expectedVersion);
        requireDraft(report);
        requireScope(CREATE, report.getOrgUnitId());
        stationEntries.release(id);
        reports.delete(report);
        reports.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** @throws BusinessException {@code REPORT_INVALID}, {@code ORDER_NOT_OPEN}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public OperationReport submit(UUID id, @Nullable String comment) {
        OperationReport report = loaded(find(id));
        requireScope(CREATE, report.getOrgUnitId());
        checkReferences(report);
        requirePayrollOpen(report, report.getDocDate());
        lifecycle.submit(report, comment);
        return saved(report);
    }

    /**
     * Duyệt một cấp; đủ cấp thì cộng (phiếu đảo: trừ) sản lượng của lệnh và ghi sổ.
     *
     * @throws BusinessException {@code REPORT_EXCEEDS}, {@code REPORT_NOT_REVERSIBLE}, {@code REPORT_INVALID}, {@code ORDER_NOT_OPEN}, lỗi của
     *     khung chứng từ
     */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:approve')")
    @Transactional
    public OperationReport approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        OperationReport report = loaded(find(id));
        ETags.requireVersion(report, expectedVersion);
        requireScope(APPROVE, report.getOrgUnitId());
        if (report.isReversal()) {
            stepUp.require();
            // Lấy trước khóa của lệnh: đủ cấp thì gỡ các dòng việc của phiếu gốc, cùng thứ tự với lần gom.
            stationEntries.lock();
        } else if (stationEntries.editedBy(CurrentUser.require().userId(), report)) {
            throw new BusinessException(
                    DocumentErrorCode.SEPARATION_VIOLATION,
                    "Bạn đã sửa, bổ sung hoặc loại dòng việc ở trạm của ca này; người khác phải duyệt.");
        }
        Set<UUID> orderIds = report.sortedLines().stream()
                .map(OperationReportLine::getProductionOrderId)
                .collect(Collectors.toSet());
        output.lock(orderIds);
        checkReferences(report);
        List<Delta> deltas = deltas(report);
        requireFits(report, output.problems(orderIds, deltas));
        if (lifecycle.approve(report, comment, exceptionReason) == DocumentStatus.APPROVED) {
            dates.requireOpen(report.getDocDate());
            requirePayrollOpen(report, report.getDocDate());
            OperationReport approved = reports.saveAndFlush(report);
            output.apply(orderIds, deltas);
            lifecycle.markPosted(approved);
            UUID reversed = approved.getReversalOfId();
            if (reversed != null) {
                stationEntries.release(reversed);
            }
            return saved(approved);
        }
        requirePayrollOpen(report, report.getDocDate());
        return saved(report);
    }

    @PreAuthorize("hasAuthority('manufacturing.operation-report:approve')")
    @Transactional
    public OperationReport returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        OperationReport report = find(id);
        ETags.requireVersion(report, expectedVersion);
        requireScope(APPROVE, report.getOrgUnitId());
        lifecycle.returnToDraft(report, comment);
        return saved(report);
    }

    /**
     * Lập phiếu đảo nháp của phiếu đã ghi sổ, ngày {@code docDate} (mặc định hôm nay, không trước ngày phiếu gốc).
     *
     * @throws BusinessException {@code REPORT_NOT_REVERSIBLE}, {@code ORDER_NOT_OPEN}, {@code VALIDATION}
     */
    @PreAuthorize("hasAuthority('manufacturing.operation-report:create')")
    @Transactional
    public OperationReport reverse(UUID id, @Nullable LocalDate docDate, @Nullable String note) {
        OperationReport original = loaded(reports.findForUpdate(id).orElseThrow(() -> notFound(id)));
        requireScope(CREATE, original.getOrgUnitId());
        if (original.getStatus() != DocumentStatus.POSTED || original.isReversal()) {
            throw new BusinessException(
                    ManufacturingErrorCode.REPORT_NOT_REVERSIBLE,
                    "Chỉ đảo được phiếu báo công đoạn đã ghi sổ và không phải phiếu đảo.");
        }
        reports.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    ManufacturingErrorCode.REPORT_NOT_REVERSIBLE,
                    "Phiếu " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        LocalDate date = docDate == null ? LocalDate.now(clock) : docDate;
        if (date.isBefore(original.getDocDate())) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Chưa lập được phiếu đảo.",
                    List.of(new FieldViolation(
                            "docDate", "Ngày đảo không trước ngày phiếu gốc (" + original.getDocDate() + ").")));
        }
        requireOpen(original.sortedLines().stream()
                .map(OperationReportLine::content)
                .toList());
        requirePayrollOpen(original, date);
        String text = note == null || note.isBlank() ? "Đảo phiếu " + original.getDocNo() : note.strip();
        return saved(OperationReport.reversalOf(original, date, text));
    }

    @PreAuthorize("hasAuthority('manufacturing.operation-report:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Khóa tháng lương lấy sau khóa ngày chốt giá thành, cùng thứ tự với việc duyệt bảng lương. */
    private void requirePayrollOpen(OperationReport report, LocalDate date) {
        hr.requirePieceworkOpen(
                date,
                report.sortedLines().stream()
                        .map(OperationReportLine::getEmployeeId)
                        .collect(Collectors.toSet()));
    }

    /** Kiểm dạng và tham chiếu của nội dung nhập rồi dựng dòng kèm lệnh và đơn giá khoán của công đoạn. */
    private List<OperationReportLine.Content> resolve(ReportContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < content.lines().size(); i++) {
            LineInput line = content.lines().get(i);
            String path = "lines[" + i + "].";
            boolean valid = checkNumber(path + "machineHours", line.machineHours(), violations)
                    & checkNumber(path + "laborHours", line.laborHours(), violations)
                    & checkNumber(path + "goodQuantity", line.goodQuantity(), violations)
                    & checkNumber(path + "rejectedQuantity", line.rejectedQuantity(), violations);
            BigDecimal total = line.machineHours()
                    .add(line.laborHours())
                    .add(line.goodQuantity())
                    .add(line.rejectedQuantity());
            if (valid && total.signum() == 0) {
                violations.add(new FieldViolation("lines[" + i + "]", "Dòng cần có giờ hoặc số lượng."));
            }
            if (!seen.add(line.operationId() + "/" + line.employeeId())) {
                violations.add(new FieldViolation(
                        path + "employeeId",
                        "Nhân viên này đã có ở dòng khác của cùng công đoạn: gộp thành một dòng."));
            }
        }
        throwIfAny(violations);
        Map<UUID, Operation> operations = output.operations(
                content.lines().stream().map(LineInput::operationId).collect(Collectors.toSet()));
        List<OperationReportLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < content.lines().size(); i++) {
            LineInput line = content.lines().get(i);
            Operation operation = operations.get(line.operationId());
            if (operation == null) {
                violations.add(
                        new FieldViolation("lines[" + i + "].operationId", "Không có công đoạn này trên lệnh nào."));
                continue;
            }
            lines.add(new OperationReportLine.Content(
                    operation.orderId(),
                    operation.id(),
                    line.employeeId(),
                    line.machineHours(),
                    line.laborHours(),
                    line.goodQuantity(),
                    line.rejectedQuantity(),
                    operation.pieceRate()));
        }
        throwIfAny(violations);
        checkReferences(content.orgUnitId(), content.docDate(), lines);
        return lines;
    }

    /** Phiếu đảo chỉ cần lệnh còn mở: nhân viên đã nghỉ hay phân xưởng ngừng dùng thì vẫn đảo được. */
    private void checkReferences(OperationReport report) {
        List<OperationReportLine.Content> lines =
                report.sortedLines().stream().map(OperationReportLine::content).toList();
        if (report.isReversal()) {
            requireOpen(lines);
        } else {
            checkReferences(report.getOrgUnitId(), report.getDocDate(), lines);
        }
    }

    private void checkReferences(UUID orgUnitId, LocalDate docDate, List<OperationReportLine.Content> lines) {
        Map<UUID, Operation> operations = requireOpen(lines);
        List<FieldViolation> violations = new ArrayList<>();
        if (!masterData.workshopUsable(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị phải là phân xưởng đang dùng."));
        }
        Map<UUID, Boolean> activeEmployees = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            OperationReportLine.Content line = lines.get(i);
            Operation operation = Objects.requireNonNull(operations.get(line.operationId()), "operation");
            if (!operation.workshopId().equals(orgUnitId)) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].operationId",
                        "Công đoạn này làm ở phân xưởng khác với phân xưởng của phiếu."));
            }
            if (docDate.isBefore(operation.orderDate())) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].operationId",
                        "Ngày phiếu trước ngày của lệnh " + operation.orderNo() + " (" + operation.orderDate() + ")."));
            }
            if (!activeEmployees.computeIfAbsent(
                    line.employeeId(),
                    id -> hr.employee(id).filter(EmployeeInfo::active).isPresent())) {
                violations.add(
                        new FieldViolation("lines[" + i + "].employeeId", "Nhân viên không có hoặc đã nghỉ việc."));
            }
        }
        throwIfAny(violations);
    }

    /** Công đoạn của các dòng, đọc mới; mọi lệnh phải đã duyệt và chưa đóng. */
    private Map<UUID, Operation> requireOpen(List<OperationReportLine.Content> lines) {
        Map<UUID, Operation> operations = output.operations(
                lines.stream().map(OperationReportLine.Content::operationId).collect(Collectors.toSet()));
        List<FieldViolation> closed = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (!Objects.requireNonNull(operations.get(lines.get(i).operationId()), "operation")
                    .open()) {
                closed.add(new FieldViolation("lines[" + i + "].operationId", "Lệnh chưa duyệt hoặc đã đóng."));
            }
        }
        if (!closed.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_NOT_OPEN,
                    "Chỉ báo công đoạn cho lệnh sản xuất đã duyệt và chưa đóng.",
                    closed);
        }
        return operations;
    }

    /**
     * Phiếu gom từ trạm đứng yên ở ca của các dòng việc (ADR 0066): dời nó sang ca khác thì ca cũ gom lại được phiếu thứ hai, tiền khoán bị trả hai
     * lần.
     */
    private void requireSameShiftWhenGathered(OperationReport report, ReportContent content) {
        boolean moved = !report.getOrgUnitId().equals(content.orgUnitId())
                || !report.getDocDate().equals(content.docDate())
                || !report.getShift().equalsIgnoreCase(content.shift().strip());
        if (moved && stationEntries.gathered(report.requireId())) {
            throw new BusinessException(
                    ManufacturingErrorCode.REPORT_INVALID,
                    "Phiếu gom từ trạm không đổi được phân xưởng, ngày hay ca: sửa giờ của dòng việc rồi gom lại, hoặc xóa phiếu.");
        }
    }

    /** ADR 0054: mỗi phân xưởng, ngày, ca một phiếu còn hiệu lực, để một ca không bị báo (và tính khoán) hai lần. */
    private void requireOnlyReport(ReportContent content, @Nullable UUID self) {
        locks.lock(TOPIC);
        reports.findEffective(content.orgUnitId(), content.docDate(), content.shift(), DocumentStatus.POSTED).stream()
                .filter(other -> !other.requireId().equals(self))
                .findFirst()
                .ifPresent(other -> {
                    String no = other.getDocNo();
                    throw new BusinessException(
                            ManufacturingErrorCode.REPORT_DUPLICATE,
                            "Phân xưởng đã có phiếu báo của ngày và ca này: " + (no == null ? other.requireId() : no)
                                    + ". Bổ sung vào phiếu đó, hoặc đảo nó rồi lập lại.");
                });
    }

    private static void requireFits(OperationReport report, List<OperationOutput.Problem> problems) {
        if (problems.isEmpty()) {
            return;
        }
        List<FieldViolation> violations = new ArrayList<>();
        Set<UUID> reported = new LinkedHashSet<>();
        List<OperationReportLine> lines = report.sortedLines();
        for (OperationOutput.Problem problem : problems) {
            if (reported.add(problem.operationId())) {
                int index = lines.stream()
                        .map(OperationReportLine::getOperationId)
                        .toList()
                        .indexOf(problem.operationId());
                violations.add(new FieldViolation(
                        index < 0 ? "lines" : "lines[" + index + "].goodQuantity", problem.message()));
            }
        }
        throw report.isReversal()
                ? new BusinessException(
                        ManufacturingErrorCode.REPORT_NOT_REVERSIBLE,
                        "Phần sản lượng của phiếu này đã được công đoạn sau hoặc phiếu nhập kho dùng tới.",
                        violations)
                : new BusinessException(
                        ManufacturingErrorCode.REPORT_EXCEEDS, "Số đạt vượt mức cho phép của lệnh.", violations);
    }

    /** Tổng theo công đoạn: một công đoạn có thể có nhiều dòng của nhiều người. */
    private static List<Delta> deltas(OperationReport report) {
        Map<UUID, Delta> byOperation = new LinkedHashMap<>();
        for (OperationReportLine line : report.sortedLines()) {
            BigDecimal good = line.getGoodQuantity();
            BigDecimal rejected = line.getRejectedQuantity();
            byOperation.merge(
                    line.getOperationId(),
                    report.isReversal()
                            ? new Delta(line.getOperationId(), good.negate(), rejected.negate())
                            : new Delta(line.getOperationId(), good, rejected),
                    (a, b) -> new Delta(
                            a.operationId(),
                            a.good().add(b.good()),
                            a.rejected().add(b.rejected())));
        }
        return List.copyOf(byOperation.values());
    }

    private static OperationReport.Header header(ReportContent content) {
        return new OperationReport.Header(content.orgUnitId(), content.docDate(), content.shift(), content.note());
    }

    private static boolean checkNumber(String field, BigDecimal value, List<FieldViolation> violations) {
        if (value.signum() < 0 || value.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
            violations.add(new FieldViolation(field, "Không âm, tối đa bốn chữ số lẻ."));
            return false;
        }
        return true;
    }

    private static void throwIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.REPORT_INVALID, "Phiếu báo công đoạn không hợp lệ.", violations);
        }
    }

    private void requireScope(String permission, UUID orgUnitId) {
        masterData.requireWriteScope(permission, orgUnitId, "phiếu báo công đoạn của phân xưởng này");
    }

    private static void requireDraft(OperationReport report) {
        if (report.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được phiếu báo công đoạn còn nháp.");
        }
    }

    private OperationReport saved(OperationReport report) {
        OperationReport saved = reports.saveAndFlush(report);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private OperationReport find(UUID id) {
        return reports.findById(id).orElseThrow(() -> notFound(id));
    }

    private static OperationReport loaded(OperationReport report) {
        report.sortedLines();
        return report;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu báo công đoạn " + id);
    }
}
