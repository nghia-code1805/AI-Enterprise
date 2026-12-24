package vn.mep.hr.internal.personnel;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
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
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/**
 * Người phụ thuộc của nhân viên ({@code /api/employees/{id}/dependents}). Mã số thuế và số giấy tờ trống khi người gọi không giữ
 * {@code hr.employee-private:read}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/employees/{employeeId}/dependents")
public class DependentController {

    private final DependentService service;

    DependentController(DependentService service) {
        this.service = service;
    }

    @GetMapping
    public List<DependentView> list(@PathVariable UUID employeeId) {
        return service.list(employeeId).stream().map(DependentController::view).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<DependentView> get(@PathVariable UUID employeeId, @PathVariable UUID id) {
        return withETag(service.get(employeeId, id));
    }

    @PostMapping
    public ResponseEntity<DependentView> create(
            @PathVariable UUID employeeId, @Valid @RequestBody DependentWriteRequest request) {
        Dependent dependent = service.create(employeeId, content(request));
        return ResponseEntity.created(
                        URI.create("/api/employees/" + employeeId + "/dependents/" + dependent.requireId()))
                .eTag(ETags.of(dependent))
                .body(view(dependent));
    }

    @PutMapping("/{id}")
    public ResponseEntity<DependentView> update(
            @PathVariable UUID employeeId,
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody DependentWriteRequest request) {
        return withETag(service.update(employeeId, id, ETags.parseIfMatch(ifMatch), content(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID employeeId,
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(employeeId, id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static Dependent.Content content(DependentWriteRequest request) {
        return new Dependent.Content(
                request.fullName().strip(),
                request.relationship(),
                request.taxCode(),
                request.idNo(),
                request.fromMonth(),
                request.toMonth());
    }

    private static ResponseEntity<DependentView> withETag(Dependent dependent) {
        return ResponseEntity.ok().eTag(ETags.of(dependent)).body(view(dependent));
    }

    private static DependentView view(Dependent dependent) {
        Dependent.Content content = dependent.content();
        boolean visible = DependentService.identityVisible();
        return new DependentView(
                dependent.requireId(),
                dependent.getEmployeeId(),
                content.fullName(),
                content.relationship(),
                visible ? content.taxCode() : null,
                visible ? content.idNo() : null,
                content.fromMonth(),
                content.toMonth(),
                Objects.requireNonNull(dependent.getVersion(), "version"));
    }

    /** {@code fromMonth}, {@code toMonth} ghi bằng ngày đầu tháng; có mã số thuế hoặc số giấy tờ. */
    public record DependentWriteRequest(
            @NotBlank @Size(max = 200) String fullName,
            @NotNull DependentRelationship relationship,

            @Nullable @Pattern(regexp = EmployeePrivateController.TAX_CODE_PATTERN)
            String taxCode,

            @Nullable @Pattern(regexp = EmployeePrivateController.ID_NO_PATTERN)
            String idNo,

            @NotNull LocalDate fromMonth,
            @Nullable LocalDate toMonth) {}

    public record DependentView(
            UUID id,
            UUID employeeId,
            String fullName,
            DependentRelationship relationship,
            @Nullable String taxCode,
            @Nullable String idNo,
            LocalDate fromMonth,
            @Nullable LocalDate toMonth,
            long version) {}
}
