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

/**
 * Tài khoản ngân hàng của một nhà cung cấp ({@code /api/suppliers/{supplierId}/bank-accounts}, ADR 0036). Quyền nhạy cảm kiểm ở
 * {@link SupplierBankAccountService}; sửa cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/suppliers/{supplierId}/bank-accounts")
public class SupplierBankAccountController {

    private final SupplierBankAccountService service;

    SupplierBankAccountController(SupplierBankAccountService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<SupplierBankAccountView> list(
            @PathVariable UUID supplierId,
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(supplierId, pageQuery.toPageable())).map(SupplierBankAccountController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<SupplierBankAccountView> get(@PathVariable UUID supplierId, @PathVariable UUID id) {
        SupplierBankAccount account = service.get(supplierId, id);
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    @PostMapping
    public ResponseEntity<SupplierBankAccountView> create(
            @PathVariable UUID supplierId, @Valid @RequestBody SupplierBankAccountCreateRequest request) {
        SupplierBankAccount account =
                service.create(supplierId, request.bankName(), request.accountNo(), request.accountHolder());
        return ResponseEntity.created(
                        URI.create("/api/suppliers/" + supplierId + "/bank-accounts/" + account.requireId()))
                .eTag(ETags.of(account))
                .body(view(account));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SupplierBankAccountView> update(
            @PathVariable UUID supplierId,
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SupplierBankAccountUpdateRequest request) {
        SupplierBankAccount account = service.update(
                supplierId,
                id,
                ETags.parseIfMatch(ifMatch),
                request.bankName(),
                request.accountNo(),
                request.accountHolder(),
                request.status());
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    private static SupplierBankAccountView view(SupplierBankAccount account) {
        return new SupplierBankAccountView(
                account.requireId(),
                account.getSupplierId(),
                account.getBankName(),
                account.getAccountNo(),
                account.getAccountHolder(),
                account.getStatus(),
                account.getDetailsChangedAt());
    }

    public record SupplierBankAccountCreateRequest(
            @NotBlank @Size(max = 200) String bankName,
            @NotBlank @Size(max = 50) String accountNo,
            @NotBlank @Size(max = 200) String accountHolder) {}

    public record SupplierBankAccountUpdateRequest(
            @NotBlank @Size(max = 200) String bankName,
            @NotBlank @Size(max = 50) String accountNo,
            @NotBlank @Size(max = 200) String accountHolder,
            @NotNull MasterStatus status) {}

    public record SupplierBankAccountView(
            UUID id,
            UUID supplierId,
            String bankName,
            String accountNo,
            String accountHolder,
            MasterStatus status,
            Instant detailsChangedAt) {}
}
