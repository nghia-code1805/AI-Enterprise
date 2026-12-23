package vn.mep.platform.internal.integration;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.contracts.integration.IntegrationResultRequest;

/**
 * Đường gateway ghi kết quả về lõi ({@code /api/integration/jobs/{id}/result}, ADR 0049). Chỉ client dịch vụ; quyền kiểm ở
 * {@link IntegrationCallbackService}. Gửi lại cùng việc là 204 mà không đổi gì.
 */
@RestController
@Profile("api")
@RequestMapping("/api/integration/jobs")
public class IntegrationCallbackController {

    private final IntegrationCallbackService service;

    IntegrationCallbackController(IntegrationCallbackService service) {
        this.service = service;
    }

    @PostMapping("/{id}/result")
    public ResponseEntity<Void> result(@PathVariable UUID id, @RequestBody IntegrationResultRequest request) {
        service.accept(id, request);
        return ResponseEntity.noContent().build();
    }
}
