package vn.mep.platform.internal.outbox;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cổng của bên vận hành cho sự kiện outbox {@code FAILED} ({@code /api/operator/outbox-events}, ADR 0033). Chỉ client dịch vụ có
 * quyền {@code operator.outbox-event:read|update} dùng được (kiểm ở {@link OutboxOperatorService}); người dùng của tenant nhận 403.
 * Client dịch vụ không cần {@code Idempotency-Key}: đặt lại hai lần thì lần sau trả 404 vì sự kiện đã không còn {@code FAILED}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/operator/outbox-events")
public class OutboxOperatorController {

    private final OutboxOperatorService service;

    OutboxOperatorController(OutboxOperatorService service) {
        this.service = service;
    }

    /** Sự kiện {@code FAILED} của mọi tenant, mới nhất trước. */
    @GetMapping
    public List<FailedEvent> listFailedOutboxEvents(@RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        return service.listFailed(limit);
    }

    /** Đưa một sự kiện {@code FAILED} về {@code PENDING} để worker chạy lại. */
    @PostMapping("/{id}/retry")
    public ResponseEntity<Void> retryOutboxEvent(@PathVariable UUID id) {
        service.retry(id);
        return ResponseEntity.noContent().build();
    }
}
