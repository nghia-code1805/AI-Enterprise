package vn.mep.manufacturing.internal.shopfloor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Phiếu báo công đoạn ({@code /api/operation-reports}, ADR 0054); quyền kiểm ở {@link OperationReportService}. */
@RestController
@Profile("api")
@RequestMapping(OperationReportController.BASE_PATH)
public class OperationReportController {

    static final String BASE_PATH = "/api/operation-reports";

    private final OperationReportService service;

    OperationReportController(OperationReportService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<OperationReportSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "shift", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, pageQuery.toPageable()))
                .map(OperationReportController::summary);
    }

    @PostMapping
    public ResponseEntity<OperationReportView> create(@Valid @RequestBody OperationReportWriteRequest request) {
        return created(service.create(content(request)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<OperationReportView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa phiếu nháp, thay cả nội dung; phiếu đảo không sửa được. */
    @PutMapping("/{id}")
    public ResponseEntity<OperationReportView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody OperationReportWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), content(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<OperationReportView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable OperationReportCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; đủ cấp thì cộng sản lượng của lệnh và ghi sổ. Phiếu đảo cần đăng nhập hai lớp. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<OperationReportView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable OperationReportApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<OperationReportView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable OperationReportCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của phiếu đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<OperationReportView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable OperationReportReverseRequest request) {
        return created(service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.note()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static OperationReportService.ReportContent content(OperationReportWriteRequest request) {
        String note = request.note();
        return new OperationReportService.ReportContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                request.shift().strip(),
                note == null || note.isBlank() ? null : note.strip(),
                request.lines().stream()
                        .map(line -> new OperationReportService.LineInput(
                                Objects.requireNonNull(line.operationId(), "operationId"),
                                Objects.requireNonNull(line.employeeId(), "employeeId"),
                                zeroIfNull(line.machineHours()),
                                zeroIfNull(line.laborHours()),
                                zeroIfNull(line.goodQuantity()),
                                zeroIfNull(line.rejectedQuantity())))
                        .toList());
    }

    private static BigDecimal zeroIfNull(@Nullable BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static ResponseEntity<OperationReportView> created(OperationReport report) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + report.requireId()))
                .eTag(ETags.of(report))
                .body(view(report));
    }

    private static ResponseEntity<OperationReportView> withETag(OperationReport report) {
        return ResponseEntity.ok().eTag(ETags.of(report)).body(view(report));
    }

    private static OperationReportSummaryView summary(OperationReport report) {
        return new OperationReportSummaryView(
                report.requireId(),
                report.getDocNo(),
                report.getDocDate(),
                report.getOrgUnitId(),
                report.getShift(),
                report.getStatus(),
                report.getReversalOfId(),
                report.getNote(),
                Objects.requireNonNull(report.getVersion(), "version"));
    }

    private static OperationReportView view(OperationReport report) {
        return new OperationReportView(
                report.requireId(),
                report.getDocNo(),
                report.getDocDate(),
                report.getOrgUnitId(),
                report.getShift(),
                report.getStatus(),
                report.getReversalOfId(),
                report.getNote(),
                report.sortedLines().stream()
                        .map(line -> new OperationReportLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getProductionOrderId(),
                                line.getOperationId(),
                                line.getEmployeeId(),
                                line.getMachineHours(),
                                line.getLaborHours(),
                                line.getGoodQuantity(),
                                line.getRejectedQuantity(),
                                line.getPieceRate(),
                                line.getPieceAmount()))
                        .toList(),
                Objects.requireNonNull(report.getVersion(), "version"));
    }

    /** Nội dung phiếu. {@code orgUnitId} là phân xưởng; mỗi phân xưởng, ngày, ca một phiếu. */
    public record OperationReportWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotBlank @Size(max = 20) String shift,
            @Nullable @Size(max = 1000) String note,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid OperationReportLineRequest> lines) {}

    /** Dòng: {@code operationId} là công đoạn của lệnh; số bỏ trống là 0; số lượng theo đơn vị cơ sở của sản phẩm. */
    public record OperationReportLineRequest(
            @NotNull UUID operationId,
            @NotNull UUID employeeId,
            @Nullable BigDecimal machineHours,
            @Nullable BigDecimal laborHours,
            @Nullable BigDecimal goodQuantity,
            @Nullable BigDecimal rejectedQuantity) {}

    public record OperationReportCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record OperationReportApproveRequest(
            @Nullable @Size(max = 500) String comment,
            @Nullable @Size(max = 500) String exceptionReason) {}

    public record OperationReportReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String note) {}

    public record OperationReportSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            String shift,
            DocumentStatus status,
            @Nullable UUID reversalOfId,
            @Nullable String note,
            long version) {}

    public record OperationReportView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            String shift,
            DocumentStatus status,
            @Nullable UUID reversalOfId,
            @Nullable String note,
            List<OperationReportLineView> lines,
            long version) {}

    public record OperationReportLineView(
            UUID id,
            int lineNo,
            UUID productionOrderId,
            UUID operationId,
            UUID employeeId,
            BigDecimal machineHours,
            BigDecimal laborHours,
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity,
            BigDecimal pieceRate,
            BigDecimal pieceAmount) {}
}
