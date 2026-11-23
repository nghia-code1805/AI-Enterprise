package vn.mep.testsupport.sample;

import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.TenantContext;

/**
 * Endpoint thăm dò cho test bảo mật: trả tenant và người dùng mà {@code TenantContext} đang giữ trong request.
 * Cố ý nhận cả query {@code tenantId} lẫn header {@code X-Tenant-Id} (quy tắc {@code TENANT_NOT_FROM_REQUEST} chỉ
 * kiểm code main) để chứng minh client gửi tenant lên cũng không đổi được kết quả. Nạp bằng {@code @Import}.
 */
@TestComponent
@RestController
@Profile("api")
@RequestMapping("/api/test")
public class TenantProbeController {

    @GetMapping("/tenant-probe")
    public TenantProbe probe(
            @RequestParam(required = false) String tenantId,
            @RequestHeader(name = "X-Tenant-Id", required = false) String tenantHeader) {
        return new TenantProbe(
                TenantContext.currentTenantId().orElse(null),
                TenantContext.currentUserId().orElse(null));
    }

    /** Kết quả thăm dò; {@code null} khi request chạy ngoài mọi phạm vi tenant. */
    public record TenantProbe(UUID tenantId, UUID userId) {}
}
