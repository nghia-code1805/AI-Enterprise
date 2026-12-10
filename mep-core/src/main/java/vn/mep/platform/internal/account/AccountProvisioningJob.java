package vn.mep.platform.internal.account;

import java.util.List;
import java.util.Set;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.account.AccountRequestRegistry.ProvisionTarget;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;

/**
 * Tạo hồ sơ người dùng cho tài khoản đã được bên vận hành tạo xong (ADR 0024): lấy yêu cầu {@code CREATE_USER} đã {@code DONE}
 * mà hồ sơ chưa có từ {@link AccountRequestRegistry} rồi, mỗi yêu cầu một transaction dưới {@link WorkerScope#callInTenant}, gọi
 * {@link AccountProvisioner}. Lỗi một yêu cầu (ví dụ {@code sub} đã là hồ sơ của tenant khác) không chặn yêu cầu khác: lần chạy kết
 * thúc {@code FAILED} kèm số yêu cầu lỗi, yêu cầu lỗi được thử lại ở lần sau. Chạy theo {@code mep.jobs.account-provisioning.cron},
 * mỗi lần một bản worker nhờ ShedLock.
 */
@Component
@Profile("worker")
public class AccountProvisioningJob {

    static final String NAME = "account-provisioning";
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.account-provisioning.lock-at-least-for:PT30S}";
    static final int BATCH_SIZE = 200;

    private static final Logger log = LoggerFactory.getLogger(AccountProvisioningJob.class);

    private final JobRunner runner;
    private final WorkerScope scope;
    private final AccountRequestRegistry registry;
    private final AccountProvisioner provisioner;

    public AccountProvisioningJob(
            JobRunner runner, WorkerScope scope, AccountRequestRegistry registry, AccountProvisioner provisioner) {
        this.runner = runner;
        runner.register(NAME);
        this.scope = scope;
        this.registry = registry;
        this.provisioner = provisioner;
    }

    @Scheduled(cron = "${mep.jobs.account-provisioning.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> {
            List<ProvisionTarget> pending = registry.toProvision(BATCH_SIZE);
            long provisioned = 0;
            int failed = 0;
            for (ProvisionTarget target : pending) {
                try {
                    Boolean did = scope.callInTenant(
                            target.tenantId(),
                            "job:" + NAME,
                            Set.of(),
                            () -> provisioner.provision(target.requestId()));
                    if (Boolean.TRUE.equals(did)) {
                        provisioned++;
                    }
                } catch (RuntimeException e) {
                    failed++;
                    log.error("Tạo hồ sơ cho yêu cầu tài khoản {} lỗi, thử lại ở lần chạy sau", target.requestId(), e);
                }
            }
            if (failed > 0) {
                throw new IllegalStateException(
                        failed + " yêu cầu tài khoản tạo hồ sơ lỗi, " + provisioned + " yêu cầu đã tạo hồ sơ");
            }
            return provisioned;
        });
    }
}
