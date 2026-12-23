package vn.mep.integration.einvoice;

import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import vn.mep.contracts.IntegrationHeaders;
import vn.mep.contracts.integration.IntegrationJobTypes;

/**
 * Nhận việc tích hợp từ core-worker ({@code POST /api/integration/jobs}, ADR 0049). Chỉ ghi việc rồi trả 202; nhà cung cấp được gọi sau
 * bởi {@link EInvoiceWorker}. Gửi lại cùng id cũng 202 mà không làm gì thêm.
 */
@RestController
@RequestMapping("/api/integration/jobs")
public class IntegrationJobController {

    private static final Set<String> SUPPORTED =
            Set.of(IntegrationJobTypes.EINVOICE_ISSUE, IntegrationJobTypes.EINVOICE_ADJUST);

    private final EInvoiceJobStore store;

    IntegrationJobController(EInvoiceJobStore store) {
        this.store = store;
    }

    /** Thân lõi gửi; {@code payload} theo loại việc. */
    public record JobRequest(
            @Nullable UUID jobId,
            @Nullable String jobType,
            @Nullable UUID tenantId,
            @Nullable JsonNode payload) {}

    @PostMapping
    public ResponseEntity<Void> receive(
            @RequestHeader(IntegrationHeaders.IDEMPOTENCY_KEY) String idempotencyKey, @RequestBody JobRequest request) {
        UUID jobId = request.jobId();
        UUID tenantId = request.tenantId();
        JsonNode payload = request.payload();
        if (jobId == null || tenantId == null || payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thiếu jobId, tenantId hoặc payload");
        }
        if (!jobId.toString().equals(idempotencyKey)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key phải là id của việc");
        }
        String jobType = request.jobType();
        if (jobType == null || !SUPPORTED.contains(jobType)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Loại việc chưa hỗ trợ");
        }
        store.receive(jobId, tenantId, jobType, payload.toString());
        return ResponseEntity.accepted().build();
    }
}
