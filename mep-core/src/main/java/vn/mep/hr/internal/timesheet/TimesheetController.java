package vn.mep.hr.internal.timesheet;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.YearMonth;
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
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.hr.internal.timeclock.PunchedDay;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Bảng công ({@code /api/timesheets}); tháng ghi bằng một ngày bất kỳ của tháng. Quyền kiểm ở {@link TimesheetService}. */
@RestController
@Profile("api")
@RequestMapping(TimesheetController.BASE_PATH)
public class TimesheetController {

    static final String BASE_PATH = "/api/timesheets";

    private final TimesheetService service;

    TimesheetController(TimesheetService service) {
        this.service = service;
    }

    /** Bảng công có tháng trong khoảng tháng của {@code from} đến tháng của {@code to}. */
    @GetMapping
    public PageResult<TimesheetSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"workMonth", "docDate", "docNo", "createdAt"},
                            defaultSort = "workMonth,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        YearMonth.from(from), YearMonth.from(to), orgUnitId, status, pageQuery.toPageable()))
                .map(TimesheetController::summary);
    }

    @PostMapping
    public ResponseEntity<TimesheetView> create(@Valid @RequestBody TimesheetWriteRequest request) {
        return created(service.create(header(request), lines(request)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TimesheetView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa bảng công nháp, thay cả bộ dòng. */
    @PutMapping("/{id}")
    public ResponseEntity<TimesheetView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody TimesheetWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), header(request), lines(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    /** Điền sẵn cả tháng, thay mọi dòng đang có. Trả phần đầu; đọc dòng ở {@code GET}. */
    @PostMapping("/{id}/prefill")
    public ResponseEntity<TimesheetSummaryView> prefill(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable TimesheetPrefillRequest request) {
        return summaryWithETag(service.prefill(
                id, ETags.parseIfMatch(ifMatch), request != null && Boolean.TRUE.equals(request.includeSubUnits())));
    }

    /** Công suy ra từ lượt quẹt thẻ cạnh dòng đang có; cần thêm quyền {@code hr.time-punch:read}. */
    @GetMapping("/{id}/punch-review")
    public TimesheetPunchReviewView punchReview(
            @PathVariable UUID id, @RequestParam(defaultValue = "false") boolean includeSubUnits) {
        TimesheetService.PunchReview review = service.punchReview(id, includeSubUnits);
        return new TimesheetPunchReviewView(
                review.incompleteShifts(),
                review.days().stream()
                        .map(reviewed -> new TimesheetPunchDayView(
                                reviewed.day(), reviewed.line() == null ? null : view(reviewed.line())))
                        .toList());
    }

    /** Điền giờ thường từ lượt quẹt thẻ, giữ giờ làm thêm trừ ngày có trong {@code overtime}. Trả phần đầu; đọc dòng ở {@code GET}. */
    @PostMapping("/{id}/apply-punches")
    public ResponseEntity<TimesheetSummaryView> applyPunches(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody TimesheetApplyPunchesRequest request) {
        List<TimesheetOvertimeRequest> overtime = request.overtime() == null ? List.of() : request.overtime();
        return summaryWithETag(service.applyPunches(
                id,
                ETags.parseIfMatch(ifMatch),
                Boolean.TRUE.equals(request.includeSubUnits()),
                overtime.stream()
                        .map(day -> new PunchLines.Overtime(
                                new TimesheetLine.Key(day.employeeId(), day.workDate()),
                                zeroIfNull(day.dayHours()),
                                zeroIfNull(day.nightHours())))
                        .toList()));
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<TimesheetSummaryView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable TimesheetCommentRequest request) {
        return summaryWithETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; đủ cấp thì ghi sổ. Phiếu đảo cần đăng nhập hai lớp. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<TimesheetSummaryView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable TimesheetApproveRequest request) {
        return summaryWithETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<TimesheetSummaryView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable TimesheetCommentRequest request) {
        return summaryWithETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của bảng công đã duyệt: 201 kèm phần đầu của phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<TimesheetSummaryView> reverse(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable TimesheetReverseRequest request) {
        Timesheet reversal = service.reverse(id, request == null ? null : blankToNull(request.note()));
        return ResponseEntity.created(location(reversal))
                .eTag(ETags.of(reversal))
                .body(summary(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    /** Điều cần kiểm, không chặn duyệt: ngày làm việc thiếu dòng, vượt giờ làm thêm, khác lượt quẹt thẻ. */
    @GetMapping("/{id}/checks")
    public List<TimesheetCheck> checks(@PathVariable UUID id) {
        return service.checks(id);
    }

    private static Timesheet.Header header(TimesheetWriteRequest request) {
        return new Timesheet.Header(
                request.orgUnitId(),
                YearMonth.from(request.workMonth()),
                request.docDate(),
                blankToNull(request.note()));
    }

    private static List<TimesheetLine.Content> lines(TimesheetWriteRequest request) {
        return request.lines().stream()
                .map(line -> new TimesheetLine.Content(
                        line.employeeId(),
                        line.workDate(),
                        line.shiftId(),
                        zeroIfNull(line.workHours()),
                        zeroIfNull(line.nightHours()),
                        zeroIfNull(line.overtimeDayHours()),
                        zeroIfNull(line.overtimeNightHours()),
                        line.leaveType(),
                        zeroIfNull(line.leaveDays())))
                .toList();
    }

    private static BigDecimal zeroIfNull(@Nullable BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static URI location(Timesheet timesheet) {
        return URI.create(BASE_PATH + "/" + timesheet.requireId());
    }

    private static ResponseEntity<TimesheetView> created(Timesheet timesheet) {
        return ResponseEntity.created(location(timesheet))
                .eTag(ETags.of(timesheet))
                .body(view(timesheet));
    }

    private static ResponseEntity<TimesheetView> withETag(Timesheet timesheet) {
        return ResponseEntity.ok().eTag(ETags.of(timesheet)).body(view(timesheet));
    }

    private static ResponseEntity<TimesheetSummaryView> summaryWithETag(Timesheet timesheet) {
        return ResponseEntity.ok().eTag(ETags.of(timesheet)).body(summary(timesheet));
    }

    private static TimesheetSummaryView summary(Timesheet timesheet) {
        return new TimesheetSummaryView(
                timesheet.requireId(),
                timesheet.getDocNo(),
                timesheet.getDocDate(),
                timesheet.getOrgUnitId(),
                timesheet.getMonth().atDay(1),
                timesheet.getStatus(),
                timesheet.getReversalOfId(),
                timesheet.getNote(),
                Objects.requireNonNull(timesheet.getVersion(), "version"));
    }

    private static TimesheetView view(Timesheet timesheet) {
        return new TimesheetView(
                summary(timesheet),
                timesheet.sortedLines().stream().map(TimesheetController::view).toList());
    }

    private static TimesheetLineView view(TimesheetLine line) {
        TimesheetLine.Content content = line.content();
        return new TimesheetLineView(
                content.employeeId(),
                content.workDate(),
                line.getDayType(),
                content.shiftId(),
                content.workHours(),
                content.nightHours(),
                content.overtimeDayHours(),
                content.overtimeNightHours(),
                content.leaveType(),
                content.leaveDays());
    }

    /** {@code lines} rỗng được khi định điền sẵn ngay sau đó. */
    public record TimesheetWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate workMonth,
            @NotNull LocalDate docDate,
            @Nullable @Size(max = 1000) String note,
            @NotNull @Size(max = 10000) List<@NotNull @Valid TimesheetLineRequest> lines) {}

    /** Một người trong một ngày; số bỏ trống là 0. Ngày nghỉ hằng tuần và ngày lễ ghi mọi giờ làm ở cột làm thêm. */
    public record TimesheetLineRequest(
            @NotNull UUID employeeId,
            @NotNull LocalDate workDate,
            @Nullable UUID shiftId,
            @Nullable BigDecimal workHours,
            @Nullable BigDecimal nightHours,
            @Nullable BigDecimal overtimeDayHours,
            @Nullable BigDecimal overtimeNightHours,
            @Nullable LeaveType leaveType,
            @Nullable BigDecimal leaveDays) {}

    public record TimesheetPrefillRequest(@Nullable Boolean includeSubUnits) {}

    public record TimesheetApplyPunchesRequest(
            @Nullable Boolean includeSubUnits,
            @Nullable @Size(max = 10000) List<@NotNull @Valid TimesheetOvertimeRequest> overtime) {}

    /** Giờ làm thêm được xác nhận cho một ngày; số bỏ trống là 0. */
    public record TimesheetOvertimeRequest(
            @NotNull UUID employeeId,
            @NotNull LocalDate workDate,
            @Nullable BigDecimal dayHours,
            @Nullable BigDecimal nightHours) {}

    /** {@code incompleteShifts} là mã ca phải khai giờ bắt đầu nghỉ trước khi điền được. */
    public record TimesheetPunchReviewView(List<String> incompleteShifts, List<TimesheetPunchDayView> days) {}

    public record TimesheetPunchDayView(
            PunchedDay day, @Nullable TimesheetLineView line) {}

    public record TimesheetCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record TimesheetApproveRequest(
            @Nullable @Size(max = 500) String comment,
            @Nullable @Size(max = 500) String exceptionReason) {}

    public record TimesheetReverseRequest(
            @Nullable @Size(max = 1000) String note) {}

    public record TimesheetSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            LocalDate workMonth,
            DocumentStatus status,
            @Nullable UUID reversalOfId,
            @Nullable String note,
            long version) {}

    public record TimesheetView(TimesheetSummaryView header, List<TimesheetLineView> lines) {}

    public record TimesheetLineView(
            UUID employeeId,
            LocalDate workDate,
            DayType dayType,
            @Nullable UUID shiftId,
            BigDecimal workHours,
            BigDecimal nightHours,
            BigDecimal overtimeDayHours,
            BigDecimal overtimeNightHours,
            @Nullable LeaveType leaveType,
            BigDecimal leaveDays) {}
}
