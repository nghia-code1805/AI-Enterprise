package vn.mep.platform.internal.tenant;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;

/**
 * Khởi tạo các tenant mới đăng ký (ADR 0021): lấy tenant {@code ACTIVE} chưa khởi tạo từ {@link TenantDirectory} rồi, mỗi
 * tenant một transaction dưới {@link WorkerScope#callInTenant}, gọi {@link TenantProvisioner}. Lỗi một tenant không chặn
 * tenant khác: lần chạy kết thúc {@code FAILED} kèm số tenant lỗi, tenant lỗi được thử lại ở lần sau. Chạy theo
 * {@code mep.jobs.tenant-provisioning.cron}, mỗi lần một bản worker nhờ ShedLock.
 */
@Component
@Profile("worker")
public class TenantProvisioningJob {

    static final String NAME = "tenant-provisioning";
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.tenant-provisioning.lock-at-least-for:PT30S}";
    static final int BATCH_SIZE = 100;

    private static final Logger log = LoggerFactory.getLogger(TenantProvisioningJob.class);

    private final JobRunner runner;
    private final WorkerScope scope;
    private final TenantDirectory directory;
    private final TenantProvisioner provisioner;

    public TenantProvisioningJob(
            JobRunner runner, WorkerScope scope, TenantDirectory directory, TenantProvisioner provisioner) {
        this.runner = runner;
        runner.register(NAME);
        this.scope = scope;
        this.directory = directory;
        this.provisioner = provisioner;
    }

    @Scheduled(cron = "${mep.jobs.tenant-provisioning.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> {
            List<UUID> pending = directory.tenantsToProvision(BATCH_SIZE);
            long provisioned = 0;
            int failed = 0;
            for (UUID tenantId : pending) {
                try {
                    Boolean did =
                            scope.callInTenant(tenantId, "job:" + NAME, Set.of(), provisioner::provisionCurrentTenant);
                    if (Boolean.TRUE.equals(did)) {
                        provisioned++;
                    }
                } catch (RuntimeException e) {
                    failed++;
                    log.error("Khởi tạo tenant {} lỗi, thử lại ở lần chạy sau", tenantId, e);
                }
            }
            if (failed > 0) {
                throw new IllegalStateException(
                        failed + " tenant khởi tạo lỗi, " + provisioned + " tenant đã khởi tạo");
            }
            return provisioned;
        });
    }
}
