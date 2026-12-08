package vn.mep.platform.internal.tenant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cổng của bên vận hành SaaS cho sổ tenant ({@code /api/operator/tenants}, ADR 0021). Chỉ client dịch vụ có quyền
 * {@code operator.tenant:*} dùng được (kiểm ở {@link TenantOperatorService}); người dùng của tenant nhận 403. Client dịch
 * vụ không cần {@code Idempotency-Key} (ADR 0014): đăng ký trùng mã là 409 nên gửi lại an toàn.
 */
@RestController
@Profile("api")
@RequestMapping("/api/operator/tenants")
public class TenantOperatorController {

    private final TenantOperatorService service;

    TenantOperatorController(TenantOperatorService service) {
        this.service = service;
    }

    /** Đăng ký doanh nghiệp thuê mới. */
    @PostMapping
    public ResponseEntity<RegisteredTenant> register(@Valid @RequestBody RegisterTenantRequest request) {
        UUID id = service.register(
                request.code(), request.name(), request.planCode(), request.adminUserId(), request.adminDisplayName());
        return ResponseEntity.status(201).body(new RegisteredTenant(id, request.code()));
    }

    /** Tạm ngưng doanh nghiệp. */
    @PostMapping("/{id}/suspend")
    public ResponseEntity<Void> suspend(@PathVariable UUID id, @Valid @RequestBody SuspendRequest request) {
        service.suspend(id, request.reason());
        return ResponseEntity.noContent().build();
    }

    /** Mở lại doanh nghiệp đang tạm ngưng. */
    @PostMapping("/{id}/reactivate")
    public ResponseEntity<Void> reactivate(@PathVariable UUID id) {
        service.reactivate(id);
        return ResponseEntity.noContent().build();
    }

    /** Body đăng ký; {@code adminUserId} và {@code adminDisplayName} đi cùng nhau hoặc cùng vắng. */
    public record RegisterTenantRequest(
            @NotBlank @Pattern(regexp = "^[a-z0-9][a-z0-9-]{0,48}[a-z0-9]$")
            String code,

            @NotBlank @Size(max = 200) String name,

            @Nullable @Size(max = 50) @Pattern(regexp = ".*[^ ].*")
            String planCode,

            @Nullable UUID adminUserId,

            @Nullable @Size(max = 200) @Pattern(regexp = ".*[^ ].*")
            String adminDisplayName) {}

    /** Body tạm ngưng. */
    public record SuspendRequest(@NotBlank @Size(max = 2000) String reason) {}

    /** Kết quả đăng ký. */
    public record RegisteredTenant(UUID id, String code) {}
}
