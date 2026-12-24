package vn.mep.hr.internal.personnel;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.hr.internal.personnel.Employee.Employment;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Nhân viên ({@code /api/employees}, ADR 0054); quyền kiểm ở {@link EmployeeService}. */
@RestController
@Profile("api")
@RequestMapping(EmployeeController.BASE_PATH)
public class EmployeeController {

    static final String BASE_PATH = "/api/employees";

    static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._/-]*$";

    private final EmployeeService service;

    EmployeeController(EmployeeService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<EmployeeView> list(
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable EmployeeStatus status,
            @SortableBy(
                            value = {"code", "fullName", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(orgUnitId, status, pageQuery.toPageable()))
                .map(EmployeeController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<EmployeeView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<EmployeeView> create(@Valid @RequestBody EmployeeCreateRequest request) {
        Employee created = service.create(
                request.code(),
                request.fullName().strip(),
                request.orgUnitId(),
                new Employment(request.hireDate(), request.leaveDate(), request.costGroup()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<EmployeeView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody EmployeeUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.fullName().strip(),
                request.orgUnitId(),
                request.status(),
                new Employment(request.hireDate(), request.leaveDate(), request.costGroup())));
    }

    private static ResponseEntity<EmployeeView> withETag(Employee employee) {
        return ResponseEntity.ok().eTag(ETags.of(employee)).body(view(employee));
    }

    private static EmployeeView view(Employee employee) {
        return new EmployeeView(
                employee.requireId(),
                employee.getCode(),
                employee.getFullName(),
                employee.getOrgUnitId(),
                employee.getStatus(),
                employee.getHireDate(),
                employee.getLeaveDate(),
                employee.getCostGroup(),
                Objects.requireNonNull(employee.getVersion(), "version"));
    }

    public record EmployeeCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String fullName,
            @NotNull UUID orgUnitId,
            @Nullable LocalDate hireDate,
            @Nullable LocalDate leaveDate,
            @Nullable CostGroup costGroup) {}

    /** Thay cả bộ: trường tùy chọn không gửi là xóa trống. */
    public record EmployeeUpdateRequest(
            @NotBlank @Size(max = 200) String fullName,
            @NotNull UUID orgUnitId,
            @NotNull EmployeeStatus status,
            @Nullable LocalDate hireDate,
            @Nullable LocalDate leaveDate,
            @Nullable CostGroup costGroup) {}

    public record EmployeeView(
            UUID id,
            String code,
            String fullName,
            UUID orgUnitId,
            EmployeeStatus status,
            @Nullable LocalDate hireDate,
            @Nullable LocalDate leaveDate,
            @Nullable CostGroup costGroup,
            long version) {}
}
