package vn.mep.masterdata.internal.bank;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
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
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Tài khoản ngân hàng của một khách hàng ({@code /api/customers/{customerId}/bank-accounts}, ADR 0036); sửa cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping("/api/customers/{customerId}/bank-accounts")
public class CustomerBankAccountController {

    private final CustomerBankAccountService service;

    CustomerBankAccountController(CustomerBankAccountService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<CustomerBankAccountView> list(
            @PathVariable UUID customerId,
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(customerId, pageQuery.toPageable())).map(CustomerBankAccountController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<CustomerBankAccountView> get(@PathVariable UUID customerId, @PathVariable UUID id) {
        CustomerBankAccount account = service.get(customerId, id);
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    @PostMapping
    public ResponseEntity<CustomerBankAccountView> create(
            @PathVariable UUID customerId, @Valid @RequestBody CustomerBankAccountCreateRequest request) {
        CustomerBankAccount account =
                service.create(customerId, request.bankName(), request.accountNo(), request.accountHolder());
        return ResponseEntity.created(
                        URI.create("/api/customers/" + customerId + "/bank-accounts/" + account.requireId()))
                .eTag(ETags.of(account))
                .body(view(account));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CustomerBankAccountView> update(
            @PathVariable UUID customerId,
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CustomerBankAccountUpdateRequest request) {
        CustomerBankAccount account = service.update(
                customerId,
                id,
                ETags.parseIfMatch(ifMatch),
                request.bankName(),
                request.accountNo(),
                request.accountHolder(),
                request.status());
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    private static CustomerBankAccountView view(CustomerBankAccount account) {
        return new CustomerBankAccountView(
                account.requireId(),
                account.getCustomerId(),
                account.getBankName(),
                account.getAccountNo(),
                account.getAccountHolder(),
                account.getStatus(),
                account.getDetailsChangedAt());
    }

    public record CustomerBankAccountCreateRequest(
            @NotBlank @Size(max = 200) String bankName,
            @NotBlank @Size(max = 50) String accountNo,
            @NotBlank @Size(max = 200) String accountHolder) {}

    public record CustomerBankAccountUpdateRequest(
            @NotBlank @Size(max = 200) String bankName,
            @NotBlank @Size(max = 50) String accountNo,
            @NotBlank @Size(max = 200) String accountHolder,
            @NotNull MasterStatus status) {}

    public record CustomerBankAccountView(
            UUID id,
            UUID customerId,
            String bankName,
            String accountNo,
            String accountHolder,
            MasterStatus status,
            @Nullable Instant detailsChangedAt) {}
}
