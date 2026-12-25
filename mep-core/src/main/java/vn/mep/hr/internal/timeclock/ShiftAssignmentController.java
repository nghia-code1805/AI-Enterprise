package vn.mep.hr.internal.timeclock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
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
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Phân ca ({@code /api/shift-assignments}); quyền kiểm ở {@link ShiftAssignmentService}. */
@RestController
@Profile("api")
@RequestMapping("/api/shift-assignments")
public class ShiftAssignmentController {

    private final ShiftAssignmentService service;

    ShiftAssignmentController(ShiftAssignmentService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ShiftAssignmentView> list(
            @RequestParam(required = false) @Nullable UUID employeeId,
            @SortableBy(
                            value = {"fromDate", "createdAt"},
                            defaultSort = "fromDate,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(employeeId, pageQuery.toPageable())).map(ShiftAssignmentController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ShiftAssignmentView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<ShiftAssignmentView> create(@Valid @RequestBody ShiftAssignmentCreateRequest request) {
        ShiftAssignment assignment =
                service.create(request.employeeId(), request.shiftId(), request.fromDate(), request.toDate());
        return ResponseEntity.created(URI.create("/api/shift-assignments/" + assignment.requireId()))
                .eTag(ETags.of(assignment))
                .body(view(assignment));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ShiftAssignmentView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ShiftAssignmentUpdateRequest request) {
        return withETag(service.update(
                id, ETags.parseIfMatch(ifMatch), request.shiftId(), request.fromDate(), request.toDate()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<ShiftAssignmentView> withETag(ShiftAssignment assignment) {
        return ResponseEntity.ok().eTag(ETags.of(assignment)).body(view(assignment));
    }

    private static ShiftAssignmentView view(ShiftAssignment assignment) {
        return new ShiftAssignmentView(
                assignment.requireId(),
                assignment.getEmployeeId(),
                assignment.getShiftId(),
                assignment.getFromDate(),
                assignment.getToDate(),
                Objects.requireNonNull(assignment.getVersion(), "version"));
    }

    /** {@code toDate} là ngày cuối theo ca này; trống là tới khi có thay đổi. */
    public record ShiftAssignmentCreateRequest(
            @NotNull UUID employeeId,
            @NotNull UUID shiftId,
            @NotNull LocalDate fromDate,
            @Nullable LocalDate toDate) {}

    public record ShiftAssignmentUpdateRequest(
            @NotNull UUID shiftId,
            @NotNull LocalDate fromDate,
            @Nullable LocalDate toDate) {}

    public record ShiftAssignmentView(
            UUID id,
            UUID employeeId,
            UUID shiftId,
            LocalDate fromDate,
            @Nullable LocalDate toDate,
            long version) {}
}
