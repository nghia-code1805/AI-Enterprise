package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.sample.JobProbeService;

/**
 * Điểm chưa chốt "method security cho job worker" (ADR 0013, ADR 0017): {@code @PreAuthorize} ở service dùng chung vẫn
 * chạy khi gọi từ worker, vì {@link WorkerScope} đặt {@code SecurityContext} của {@code SystemActor} với đúng các quyền
 * mà job hay handler khai báo. Có quyền thì chạy, thiếu quyền thì {@code AccessDeniedException}, ngoài phạm vi (không có
 * authentication) thì {@code AuthenticationCredentialsNotFoundException} (đúng điều ghi ở điểm chưa chốt cũ).
 */
@MepWorkerIntegrationTest
class WorkerMethodSecurityIT {

    @Autowired
    WorkerScope scope;

    @Autowired
    JobProbeService service;

    @Test
    void serviceRunsWhenTheJobDeclaresThePermission() {
        String result = scope.callGlobal("job:probe", Set.of("tst.job:run"), service::run);

        assertThat(result).isEqualTo("đã chạy");
    }

    @Test
    void serviceRunsInTenantScopeWhenThePermissionIsDeclared() {
        String result = scope.callInTenant(TENANT_A, "outbox:probe", Set.of("tst.job:run"), service::run);

        assertThat(result).isEqualTo("đã chạy");
    }

    @Test
    void serviceIsDeniedWhenThePermissionIsNotDeclared() {
        assertThatThrownBy(() -> scope.callGlobal("job:probe", Set.of("tst.other:run"), service::run))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> scope.callInTenant(TENANT_A, "job:probe", Set.of(), service::run))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void identityDoesNotLeakOutOfTheScope() {
        scope.callGlobal("job:probe", Set.of("tst.job:run"), service::run);

        // Sau phạm vi không còn danh tính hệ thống: gọi service lần nữa là lỗi "không có authentication".
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThatThrownBy(service::run).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }
}
