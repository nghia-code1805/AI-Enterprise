package vn.mep.platform.internal.account;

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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.account.AccountRequestService.ImportSummary;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Yêu cầu tài khoản của doanh nghiệp mình ({@code /api/account-requests}, ADR 0024). Controller chỉ chuyển lời gọi sang
 * {@link AccountRequestService} (quyền kiểm ở service) và không nhận tenant từ request. {@code POST} cần {@code Idempotency-Key}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/account-requests")
public class AccountRequestController {

    private final AccountRequestService service;

    AccountRequestController(AccountRequestService service) {
        this.service = service;
    }

    /** Danh sách yêu cầu, mới nhất trước; lọc theo trạng thái nếu có. */
    @GetMapping
    public PageResult<AccountRequestView> list(
            @RequestParam(required = false) @Nullable AccountRequestStatus status,
            @SortableBy(
                            value = {"createdAt", "status"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(status, pageQuery.toPageable())).map(AccountRequestController::view);
    }

    @GetMapping("/{id}")
    public AccountRequestView get(@PathVariable UUID id) {
        return view(service.get(id));
    }

    /** Gửi yêu cầu tạo tài khoản cho một người. */
    @PostMapping
    public ResponseEntity<AccountRequestView> create(@Valid @RequestBody CreateAccountRequest request) {
        AccountRequest created = service.requestCreate(request.username(), request.email(), request.displayName());
        return ResponseEntity.created(URI.create("/api/account-requests/" + created.requireId()))
                .body(view(created));
    }

    /** Khóa tài khoản của một người dùng (hồ sơ bị đặt DISABLED ngay; bên vận hành khóa tài khoản Keycloak). */
    @PostMapping("/disable")
    public ResponseEntity<AccountRequestView> disable(@Valid @RequestBody DisableAccountRequest request) {
        AccountRequest created = service.requestDisable(request.userId());
        return ResponseEntity.created(URI.create("/api/account-requests/" + created.requireId()))
                .body(view(created));
    }

    /** Mở lại tài khoản đã khóa của một người dùng (hồ sơ hoạt động lại ngay; đăng nhập được khi bên vận hành mở xong). */
    @PostMapping("/enable")
    public ResponseEntity<AccountRequestView> enable(@Valid @RequestBody EnableAccountRequest request) {
        AccountRequest created = service.requestEnable(request.userId());
        return ResponseEntity.created(URI.create("/api/account-requests/" + created.requireId()))
                .body(view(created));
    }

    /**
     * Nhập nhiều yêu cầu tạo tài khoản: thân {@code text/csv} thô (UTF-8), dòng đầu {@code username,email,display_name}. Không dùng
     * {@code multipart} (ADR 0014, {@code Idempotency-Key} đọc thân trước controller). Luôn 200 kèm kết quả từng dòng.
     */
    @PostMapping(path = "/import", consumes = "text/csv")
    public ImportSummary importCsv(@RequestBody byte[] body) {
        return service.importCsv(body);
    }

    private static AccountRequestView view(AccountRequest r) {
        return new AccountRequestView(
                r.requireId(),
                r.getRequestType(),
                r.getUsername(),
                r.getEmail(),
                r.getDisplayName(),
                r.getUserId(),
                r.getStatus(),
                r.getRejectReason(),
                r.getKeycloakSub(),
                r.getProvisionedAt() != null,
                r.getCreatedAt(),
                r.getCompletedAt());
    }

    /** Yêu cầu tài khoản; {@code accountId} là {@code sub} của tài khoản đã tạo, {@code provisioned}: hồ sơ ở lõi đã có. */
    public record AccountRequestView(
            UUID id,
            AccountRequestType requestType,
            @Nullable String username,
            @Nullable String email,
            @Nullable String displayName,
            @Nullable UUID userId,
            AccountRequestStatus status,
            @Nullable String rejectReason,
            @Nullable UUID accountId,
            boolean provisioned,
            @Nullable Instant createdAt,
            @Nullable Instant completedAt) {}

    /** Body gửi yêu cầu tạo tài khoản. */
    public record CreateAccountRequest(
            @NotBlank @Size(max = 100) String username,
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 200) String displayName) {}

    /** Body gửi yêu cầu khóa tài khoản: {@code userId} là id hồ sơ ({@code sub} của tài khoản). */
    public record DisableAccountRequest(@NotNull UUID userId) {}

    /** Body gửi yêu cầu mở lại tài khoản. */
    public record EnableAccountRequest(@NotNull UUID userId) {}
}
