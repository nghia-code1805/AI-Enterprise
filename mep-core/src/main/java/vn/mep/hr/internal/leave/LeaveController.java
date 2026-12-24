package vn.mep.hr.internal.leave;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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

/** Đơn nghỉ ({@code /api/leave-requests}) và phép năm ({@code /api/leave-entitlements}); quyền kiểm ở {@link LeaveService}. */
@RestController
@Profile("api")
@RequestMapping("/api")
public class LeaveController {

    private static final String REQUESTS = "/leave-requests";
    private static final String ENTITLEMENTS = "/leave-entitlements";

    private final LeaveService service;

    LeaveController(LeaveService service) {
        this.service = service;
    }

    /** Đơn chạm khoảng {@code [from, to]}. */
    @GetMapping(REQUESTS)
    public PageResult<LeaveRequestView> list(
            @RequestParam(required = false) @Nullable UUID employeeId,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @SortableBy(
                            value = {"fromDate", "docDate", "docNo", "createdAt"},
                            defaultSort = "fromDate,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(employeeId, status, from, to, pageQuery.toPageable()))
                .map(LeaveController::view);
    }

    @PostMapping(REQUESTS)
    public ResponseEntity<LeaveRequestView> create(@Valid @RequestBody LeaveRequestWriteRequest request) {
        return created(service.create(request.docDate(), content(request)));
    }

    @GetMapping(REQUESTS + "/{id}")
    public ResponseEntity<LeaveRequestView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping(REQUESTS + "/{id}")
    public ResponseEntity<LeaveRequestView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody LeaveRequestWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), request.docDate(), content(request)));
    }

    @DeleteMapping(REQUESTS + "/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping(REQUESTS + "/{id}/submit")
    public ResponseEntity<LeaveRequestView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable LeaveCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping(REQUESTS + "/{id}/approve")
    public ResponseEntity<LeaveRequestView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable LeaveApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping(REQUESTS + "/{id}/return")
    public ResponseEntity<LeaveRequestView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable LeaveCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập đơn hủy nháp cho đơn đã duyệt: 201 kèm đơn hủy. */
    @PostMapping(REQUESTS + "/{id}/cancel")
    public ResponseEntity<LeaveRequestView> cancel(
            @PathVariable UUID id, @Valid @RequestBody LeaveCancelRequest request) {
        return created(service.cancel(id, request.reason().strip()));
    }

    @GetMapping(REQUESTS + "/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    @GetMapping(ENTITLEMENTS)
    public PageResult<LeaveEntitlementView> entitlements(
            @RequestParam int year,
            @RequestParam(required = false) @Nullable UUID employeeId,
            @SortableBy(value = "createdAt", defaultSort = "createdAt,asc") PageQuery pageQuery) {
        return PageResult.of(service.balances(year, employeeId, pageQuery.toPageable()))
                .map(LeaveController::view);
    }

    @PostMapping(ENTITLEMENTS)
    public ResponseEntity<LeaveEntitlementView> addEntitlement(
            @Valid @RequestBody LeaveEntitlementCreateRequest request) {
        LeaveService.Balance balance = service.addEntitlement(
                request.employeeId(),
                request.year(),
                request.entitledDays(),
                zeroIfNull(request.openingUsedDays()),
                blankToNull(request.note()));
        return ResponseEntity.created(URI.create(
                        "/api" + ENTITLEMENTS + "/" + balance.entitlement().requireId()))
                .eTag(ETags.of(balance.entitlement()))
                .body(view(balance));
    }

    @PutMapping(ENTITLEMENTS + "/{id}")
    public ResponseEntity<LeaveEntitlementView> changeEntitlement(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody LeaveEntitlementUpdateRequest request) {
        LeaveService.Balance balance = service.changeEntitlement(
                id,
                ETags.parseIfMatch(ifMatch),
                request.entitledDays(),
                zeroIfNull(request.openingUsedDays()),
                blankToNull(request.note()));
        return ResponseEntity.ok().eTag(ETags.of(balance.entitlement())).body(view(balance));
    }

    private static LeaveRequest.Content content(LeaveRequestWriteRequest request) {
        return new LeaveRequest.Content(
                request.employeeId(),
                request.leaveType(),
                request.fromDate(),
                request.toDate(),
                request.days(),
                blankToNull(request.reason()));
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BigDecimal zeroIfNull(@Nullable BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static ResponseEntity<LeaveRequestView> created(LeaveRequest request) {
        return ResponseEntity.created(URI.create("/api" + REQUESTS + "/" + request.requireId()))
                .eTag(ETags.of(request))
                .body(view(request));
    }

    private static ResponseEntity<LeaveRequestView> withETag(LeaveRequest request) {
        return ResponseEntity.ok().eTag(ETags.of(request)).body(view(request));
    }

    private static LeaveRequestView view(LeaveRequest request) {
        LeaveRequest.Content content = request.content();
        return new LeaveRequestView(
                request.requireId(),
                request.getDocNo(),
                request.getDocDate(),
                request.getOrgUnitId(),
                request.getStatus(),
                request.getReversalOfId(),
                content.employeeId(),
                content.leaveType(),
                content.fromDate(),
                content.toDate(),
                content.days(),
                content.reason(),
                Objects.requireNonNull(request.getVersion(), "version"));
    }

    private static LeaveEntitlementView view(LeaveService.Balance balance) {
        LeaveEntitlement entitlement = balance.entitlement();
        return new LeaveEntitlementView(
                entitlement.requireId(),
                entitlement.getEmployeeId(),
                entitlement.getLeaveYear(),
                entitlement.getEntitledDays(),
                entitlement.getOpeningUsedDays(),
                balance.usedDays(),
                balance.remainingDays(),
                entitlement.getNote(),
                Objects.requireNonNull(entitlement.getVersion(), "version"));
    }

    /** {@code docDate} trống là hôm nay; đơn vị của đơn là đơn vị của nhân viên. */
    public record LeaveRequestWriteRequest(
            @Nullable LocalDate docDate,
            @NotNull UUID employeeId,
            @NotNull LeaveType leaveType,
            @NotNull LocalDate fromDate,
            @NotNull LocalDate toDate,
            @NotNull BigDecimal days,
            @Nullable @Size(max = 500) String reason) {}

    public record LeaveCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record LeaveApproveRequest(
            @Nullable @Size(max = 500) String comment,
            @Nullable @Size(max = 500) String exceptionReason) {}

    public record LeaveCancelRequest(
            @NotBlank @Size(max = 500) String reason) {}

    /** {@code reversalOfId} khác trống là đơn hủy của đơn đó. */
    public record LeaveRequestView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            @Nullable UUID reversalOfId,
            UUID employeeId,
            LeaveType leaveType,
            LocalDate fromDate,
            LocalDate toDate,
            BigDecimal days,
            @Nullable String reason,
            long version) {}

    public record LeaveEntitlementCreateRequest(
            @NotNull UUID employeeId,
            @Min(2000) @Max(2999) int year,
            @NotNull BigDecimal entitledDays,
            @Nullable BigDecimal openingUsedDays,
            @Nullable @Size(max = 500) String note) {}

    public record LeaveEntitlementUpdateRequest(
            @NotNull BigDecimal entitledDays,
            @Nullable BigDecimal openingUsedDays,
            @Nullable @Size(max = 500) String note) {}

    /** {@code usedDays} gồm số đã nghỉ trước khi dùng MEP và mọi đơn phép năm đang có hiệu lực. */
    public record LeaveEntitlementView(
            UUID id,
            UUID employeeId,
            int year,
            BigDecimal entitledDays,
            BigDecimal openingUsedDays,
            BigDecimal usedDays,
            BigDecimal remainingDays,
            @Nullable String note,
            long version) {}
}
