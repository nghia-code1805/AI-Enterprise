package vn.mep.hr.internal.personnel;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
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

/** Tài khoản nhận lương của nhân viên ({@code /api/employees/{id}/bank-accounts}, ADR 0056). */
@RestController
@Profile("api")
@RequestMapping("/api/employees/{employeeId}/bank-accounts")
public class EmployeeBankAccountController {

    static final String ACCOUNT_NO_PATTERN = "^[A-Za-z0-9-]{4,50}$";

    private final EmployeeBankAccountService service;

    EmployeeBankAccountController(EmployeeBankAccountService service) {
        this.service = service;
    }

    @GetMapping
    public List<EmployeeBankAccountView> list(@PathVariable UUID employeeId) {
        return service.list(employeeId).stream()
                .map(EmployeeBankAccountController::view)
                .toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<EmployeeBankAccountView> get(@PathVariable UUID employeeId, @PathVariable UUID id) {
        return withETag(service.get(employeeId, id));
    }

    @PostMapping
    public ResponseEntity<EmployeeBankAccountView> create(
            @PathVariable UUID employeeId, @Valid @RequestBody EmployeeBankAccountCreateRequest request) {
        EmployeeBankAccount account =
                service.create(employeeId, details(request.bankName(), request.accountNo(), request.accountHolder()));
        return ResponseEntity.created(
                        URI.create("/api/employees/" + employeeId + "/bank-accounts/" + account.requireId()))
                .eTag(ETags.of(account))
                .body(view(account));
    }

    @PutMapping("/{id}")
    public ResponseEntity<EmployeeBankAccountView> update(
            @PathVariable UUID employeeId,
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody EmployeeBankAccountUpdateRequest request) {
        return withETag(service.update(
                employeeId,
                id,
                ETags.parseIfMatch(ifMatch),
                details(request.bankName(), request.accountNo(), request.accountHolder()),
                request.status()));
    }

    private static EmployeeBankAccount.Details details(String bankName, String accountNo, String accountHolder) {
        return new EmployeeBankAccount.Details(bankName.strip(), accountNo, accountHolder.strip());
    }

    private static ResponseEntity<EmployeeBankAccountView> withETag(EmployeeBankAccount account) {
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    private static EmployeeBankAccountView view(EmployeeBankAccount account) {
        EmployeeBankAccount.Details details = account.details();
        return new EmployeeBankAccountView(
                account.requireId(),
                account.getEmployeeId(),
                details.bankName(),
                details.accountNo(),
                details.accountHolder(),
                account.getStatus(),
                account.getDetailsChangedAt(),
                Objects.requireNonNull(account.getVersion(), "version"));
    }

    public record EmployeeBankAccountCreateRequest(
            @NotBlank @Size(max = 200) String bankName,
            @NotNull @Pattern(regexp = ACCOUNT_NO_PATTERN) String accountNo,
            @NotBlank @Size(max = 200) String accountHolder) {}

    public record EmployeeBankAccountUpdateRequest(
            @NotBlank @Size(max = 200) String bankName,
            @NotNull @Pattern(regexp = ACCOUNT_NO_PATTERN) String accountNo,
            @NotBlank @Size(max = 200) String accountHolder,
            @NotNull EmployeeStatus status) {}

    public record EmployeeBankAccountView(
            UUID id,
            UUID employeeId,
            String bankName,
            String accountNo,
            String accountHolder,
            EmployeeStatus status,
            Instant detailsChangedAt,
            long version) {}
}
