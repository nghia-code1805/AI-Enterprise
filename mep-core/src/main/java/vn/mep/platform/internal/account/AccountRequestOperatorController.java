package vn.mep.platform.internal.account;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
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

/**
 * Cổng của đội vận hành cho hàng đợi yêu cầu tài khoản ({@code /api/operator/account-requests}, ADR 0024). Chỉ client dịch vụ có
 * quyền {@code operator.account-request:*} dùng được (kiểm ở {@link AccountRequestOperatorService}); người dùng của tenant nhận 403.
 * Client dịch vụ không cần {@code Idempotency-Key} (ADR 0014): gửi lại một thao tác là 409 {@code ACCOUNT_REQUEST_INVALID_STATE}
 * nên không làm hai lần.
 */
@RestController
@Profile("api")
@RequestMapping("/api/operator/account-requests")
public class AccountRequestOperatorController {

    private final AccountRequestOperatorService service;

    AccountRequestOperatorController(AccountRequestOperatorService service) {
        this.service = service;
    }

    /** Yêu cầu còn mở của mọi tenant theo thứ tự gửi (tối đa {@value AccountRequestOperatorService#MAX_BATCH}). */
    @GetMapping
    public List<OpenAccountRequest> list(
            @RequestParam(required = false) @Nullable AccountRequestStatus status,
            @RequestParam(defaultValue = "100") int limit) {
        return service.listOpen(status, limit);
    }

    @PostMapping("/{id}/claim")
    public ResponseEntity<Void> claim(@PathVariable UUID id) {
        service.claim(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/complete")
    public ResponseEntity<Void> complete(@PathVariable UUID id, @Valid @RequestBody CompleteRequest request) {
        service.complete(id, request.keycloakSub());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<Void> reject(@PathVariable UUID id, @Valid @RequestBody RejectRequest request) {
        service.reject(id, request.reason());
        return ResponseEntity.noContent().build();
    }

    /** Body báo xong: {@code keycloakSub} bắt buộc khi tạo tài khoản, để trống khi khóa. */
    public record CompleteRequest(@Nullable UUID keycloakSub) {}

    /** Body từ chối. */
    public record RejectRequest(@NotBlank @Size(max = 2000) String reason) {}
}
