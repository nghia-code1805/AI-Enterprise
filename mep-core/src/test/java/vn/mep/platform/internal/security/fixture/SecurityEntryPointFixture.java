package vn.mep.platform.internal.security.fixture;

import java.util.UUID;
import vn.mep.platform.kernel.TenantContext;

/**
 * Hợp lệ: lớp trong gói {@code vn.mep.platform.internal.security} mở phạm vi tenant bằng giá trị đã kiểm chứng từ
 * JWT, như filter bảo mật sẽ làm ở mỗi request. {@code ArchitectureRulesTest} nạp đích danh lớp này để chứng minh
 * quy tắc cho phép gói đó.
 */
public final class SecurityEntryPointFixture {

    private SecurityEntryPointFixture() {}

    /** Chạy {@code action} dưới tenant và người dùng lấy từ claim đã kiểm chứng. */
    public static void runWithVerifiedClaims(UUID tenantClaim, UUID subjectClaim, Runnable action) {
        TenantContext.runAs(tenantClaim, subjectClaim, action);
    }
}
