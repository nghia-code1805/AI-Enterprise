package vn.mep.integration.job;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

/**
 * Nhận việc tích hợp từ core-worker ({@code POST /api/integration/jobs}, ADR 0049). Chỉ ghi việc rồi trả 202; hệ thống ngoài được gọi sau
 * bởi bên làm loại việc đó ({@link JobReceiver}). Gửi lại cùng id cũng 202 mà không làm gì thêm.
 */
@RestController
@RequestMapping("/api/integration/jobs")
public class IntegrationJobController {

    private final Map<String, JobReceiver> receivers = new HashMap<>();

    IntegrationJobController(List<JobReceiver> receivers) {
        for (JobReceiver receiver : receivers) {
            for (String jobType : receiver.jobTypes()) {
                if (this.receivers.put(jobType, receiver) != null) {
                    throw new IllegalStateException("Hai bên cùng nhận loại việc " + jobType);
                }
            }
        }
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
        JobReceiver receiver = jobType == null ? null : receivers.get(jobType);
        if (jobType == null || receiver == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Loại việc chưa hỗ trợ");
        }
        receiver.receive(jobId, tenantId, jobType, payload.toString());
        return ResponseEntity.accepted().build();
    }
}
