package vn.mep.platform.internal.tenant;

import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.BusinessException;

/**
 * Đăng ký hai tenant mẫu của realm dev (A và B, khớp {@code tenant_id} của người dùng mẫu ở
 * {@code infra/keycloak/realm-mep.json}) lúc lõi khởi động ở máy dev, vì tenant chưa đăng ký bị từ chối ở mỗi request
 * (ADR 0021). Chạy lại không lỗi: tenant đã có thì bỏ qua. Chỉ khi có cả profile {@code api} (cần bảng của Flyway) và
 * {@code dev}; môi trường thật không bao giờ chạy lớp này.
 */
@Component
@Profile("api & dev")
class DevTenantSeeder implements ApplicationRunner {

    static final UUID TENANT_A = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    static final UUID TENANT_B = UUID.fromString("0193a000-0000-7000-8000-00000000000b");

    private final TenantRegistry registry;

    DevTenantSeeder(TenantRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed(TENANT_A, "tenant-a", "Doanh nghiệp mẫu A");
        seed(TENANT_B, "tenant-b", "Doanh nghiệp mẫu B");
    }

    private void seed(UUID id, String code, String name) {
        try {
            registry.register(id, code, name, TenantOperatorService.DEFAULT_PLAN, null, null, "dev-seeder");
        } catch (BusinessException alreadyRegistered) {
            // Đã có từ lần chạy trước (hoặc từ migration của test): bỏ qua.
        }
    }
}
