package vn.mep.finance.internal.cash;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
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
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Quỹ tiền mặt và tài khoản ngân hàng ({@code /api/cash-accounts}, ADR 0035). Quyền kiểm ở {@link CashAccountService}; sửa cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping("/api/cash-accounts")
public class CashAccountController {

    private static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._-]*$";

    private static final String LEDGER_PATTERN = "^[0-9][0-9A-Za-z.-]{2,19}$";

    private final CashAccountService service;

    CashAccountController(CashAccountService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<CashAccountView> list(
            @RequestParam(required = false) @Nullable CashAccountStatus status,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(status, pageQuery.toPageable())).map(CashAccountController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<CashAccountView> get(@PathVariable UUID id) {
        CashAccount account = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    @PostMapping
    public ResponseEntity<CashAccountView> create(@Valid @RequestBody CashAccountCreateRequest request) {
        CashAccount account = service.create(
                request.code(),
                request.name().strip(),
                request.kind(),
                request.ledgerAccountCode(),
                request.orgUnitId(),
                blankToNull(request.bankName()),
                blankToNull(request.bankAccountNo()));
        return ResponseEntity.created(URI.create("/api/cash-accounts/" + account.requireId()))
                .eTag(ETags.of(account))
                .body(view(account));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CashAccountView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CashAccountUpdateRequest request) {
        CashAccount account = service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                blankToNull(request.bankName()),
                blankToNull(request.bankAccountNo()),
                request.status());
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    private static CashAccountView view(CashAccount account) {
        return new CashAccountView(
                account.requireId(),
                account.getCode(),
                account.getName(),
                account.getKind(),
                account.getLedgerAccountCode(),
                account.getOrgUnitId(),
                account.getBankName(),
                account.getBankAccountNo(),
                account.getStatus());
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record CashAccountCreateRequest(
            @NotBlank @Size(max = 30) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,
            @NotNull CashKind kind,

            @NotBlank @Pattern(regexp = LEDGER_PATTERN) String ledgerAccountCode,

            @NotNull UUID orgUnitId,
            @Nullable @Size(max = 200) String bankName,
            @Nullable @Size(max = 50) String bankAccountNo) {}

    /** Thay nguyên tên, thông tin ngân hàng và trạng thái (mã, loại, số hiệu sổ cái và đơn vị không đổi). */
    public record CashAccountUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Nullable @Size(max = 200) String bankName,
            @Nullable @Size(max = 50) String bankAccountNo,
            @NotNull CashAccountStatus status) {}

    public record CashAccountView(
            UUID id,
            String code,
            String name,
            CashKind kind,
            String ledgerAccountCode,
            UUID orgUnitId,
            @Nullable String bankName,
            @Nullable String bankAccountNo,
            CashAccountStatus status) {}
}
