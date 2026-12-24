package vn.mep.hr.internal.personnel;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Past;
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
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/** Dữ liệu cá nhân của nhân viên ({@code /api/employees/{id}/private}, ADR 0056); chưa khai thì {@code GET} là 404. */
@RestController
@Profile("api")
@RequestMapping("/api/employees/{employeeId}/private")
public class EmployeePrivateController {

    /** Mã số thuế cá nhân: 10 chữ số (có thể thêm -3 chữ số) hoặc số định danh 12 chữ số. */
    static final String TAX_CODE_PATTERN = "^([0-9]{10}(-[0-9]{3})?|[0-9]{12})$";

    static final String ID_NO_PATTERN = "^[A-Za-z0-9-]{5,30}$";

    static final String SOCIAL_INSURANCE_PATTERN = "^[0-9]{10,12}$";

    private final EmployeePrivateService service;

    EmployeePrivateController(EmployeePrivateService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<EmployeePrivateView> get(@PathVariable UUID employeeId) {
        return withETag(service.get(employeeId));
    }

    @PostMapping
    public ResponseEntity<EmployeePrivateView> create(
            @PathVariable UUID employeeId, @Valid @RequestBody EmployeePrivateRequest request) {
        EmployeePrivate row = service.create(employeeId, content(request));
        return ResponseEntity.created(URI.create("/api/employees/" + employeeId + "/private"))
                .eTag(ETags.of(row))
                .body(view(row));
    }

    @PutMapping
    public ResponseEntity<EmployeePrivateView> update(
            @PathVariable UUID employeeId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody EmployeePrivateRequest request) {
        return withETag(service.update(employeeId, ETags.parseIfMatch(ifMatch), content(request)));
    }

    private static EmployeePrivate.Content content(EmployeePrivateRequest request) {
        return new EmployeePrivate.Content(
                request.birthDate(),
                request.idNo(),
                request.idIssuedOn(),
                Texts.blankToNull(request.idIssuedAt()),
                request.taxCode(),
                request.socialInsuranceNo(),
                Texts.blankToNull(request.address()),
                Texts.blankToNull(request.phone()));
    }

    private static ResponseEntity<EmployeePrivateView> withETag(EmployeePrivate row) {
        return ResponseEntity.ok().eTag(ETags.of(row)).body(view(row));
    }

    private static EmployeePrivateView view(EmployeePrivate row) {
        EmployeePrivate.Content content = row.content();
        return new EmployeePrivateView(
                row.getEmployeeId(),
                content.birthDate(),
                content.idNo(),
                content.idIssuedOn(),
                content.idIssuedAt(),
                content.taxCode(),
                content.socialInsuranceNo(),
                content.address(),
                content.phone(),
                Objects.requireNonNull(row.getVersion(), "version"));
    }

    /** Thay cả bộ: trường không gửi là xóa trống. */
    public record EmployeePrivateRequest(
            @Nullable @Past LocalDate birthDate,
            @Nullable @Pattern(regexp = ID_NO_PATTERN) String idNo,
            @Nullable LocalDate idIssuedOn,
            @Nullable @Size(max = 200) String idIssuedAt,
            @Nullable @Pattern(regexp = TAX_CODE_PATTERN) String taxCode,

            @Nullable @Pattern(regexp = SOCIAL_INSURANCE_PATTERN)
            String socialInsuranceNo,

            @Nullable @Size(max = 500) String address,
            @Nullable @Size(max = 30) String phone) {}

    public record EmployeePrivateView(
            UUID employeeId,
            @Nullable LocalDate birthDate,
            @Nullable String idNo,
            @Nullable LocalDate idIssuedOn,
            @Nullable String idIssuedAt,
            @Nullable String taxCode,
            @Nullable String socialInsuranceNo,
            @Nullable String address,
            @Nullable String phone,
            long version) {}
}
