package vn.mep.accounting.internal.account;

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

/** Tài khoản kế toán chi tiết của tenant ({@code /api/accounts}, ADR 0029). Quyền kiểm ở {@link AccountService}; sửa cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping("/api/accounts")
public class AccountController {

    private static final String CODE_PATTERN = "^[0-9][0-9A-Za-z._-]*$";

    private final AccountService service;

    AccountController(AccountService service) {
        this.service = service;
    }

    /** Danh sách theo số hiệu; {@code systemCode} lọc theo tài khoản cấp 1 của danh mục. */
    @GetMapping
    public PageResult<AccountView> list(
            @RequestParam(required = false) @Nullable @Pattern(regexp = "^[0-9]{3,10}$") String systemCode,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(systemCode, pageQuery.toPageable())).map(AccountController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<AccountView> get(@PathVariable UUID id) {
        Account account = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    @PostMapping
    public ResponseEntity<AccountView> create(@Valid @RequestBody AccountCreateRequest request) {
        Account account = service.create(
                request.code(), request.name().strip(), request.catalogCode(), request.parentId(), request.reportTag());
        return ResponseEntity.created(URI.create("/api/accounts/" + account.requireId()))
                .eTag(ETags.of(account))
                .body(view(account));
    }

    @PutMapping("/{id}")
    public ResponseEntity<AccountView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody AccountUpdateRequest request) {
        Account account = service.update(
                id, ETags.parseIfMatch(ifMatch), request.name().strip(), request.status(), request.reportTag());
        return ResponseEntity.ok().eTag(ETags.of(account)).body(view(account));
    }

    private static AccountView view(Account account) {
        return new AccountView(
                account.requireId(),
                account.getCode(),
                account.getName(),
                account.getCatalogCode(),
                account.getSystemCode(),
                account.getParentId(),
                account.getStatus(),
                account.getReportTag());
    }

    public record AccountCreateRequest(
            @NotBlank @Size(max = 20) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,

            @NotBlank @Pattern(regexp = "^[0-9]{3,10}$") String catalogCode,

            @Nullable UUID parentId,

            /** Nhãn báo cáo tài chính (ADR 0043); trống là ngắn hạn. */
            @Nullable AccountReportTag reportTag) {}

    /** {@code PUT} thay cả nhãn: bỏ trống {@code reportTag} là gỡ nhãn. */
    public record AccountUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull AccountStatus status,
            @Nullable AccountReportTag reportTag) {}

    public record AccountView(
            UUID id,
            String code,
            String name,
            String catalogCode,
            String systemCode,
            @Nullable UUID parentId,
            AccountStatus status,
            @Nullable AccountReportTag reportTag) {}
}
