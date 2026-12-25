package vn.mep.platform.internal.integration;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.tenant.TenantSweep;
import vn.mep.platform.kernel.BusinessException;

/**
 * Áp kết quả tích hợp mà gateway đã ghi về vào chứng từ nguồn (ADR 0049), theo từng tenant đang hoạt động, mỗi kết quả một transaction.
 * Lỗi nghiệp vụ thì kết quả được đánh dấu đã áp và việc {@code FAILED} kèm lý do; lỗi kỹ thuật thì để lại, lần chạy sau thử lại, và
 * không chặn kết quả khác (lần chạy đó là {@code FAILED}).
 */
@Component
@Profile("worker")
public class IntegrationResultJob {

    static final String NAME = "integration-results";
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.integration-results.lock-at-least-for:PT30S}";
    static final int BATCH_SIZE = 200;

    private static final Logger log = LoggerFactory.getLogger(IntegrationResultJob.class);

    private final JobRunner runner;
    private final WorkerScope scope;
    private final TenantSweep tenants;
    private final IntegrationResultApplier applier;
    private final PendingResults pending;

    IntegrationResultJob(
            JobRunner runner,
            WorkerScope scope,
            TenantSweep tenants,
            IntegrationResultApplier applier,
            PendingResults pending) {
        this.runner = runner;
        runner.register(NAME);
        this.scope = scope;
        this.tenants = tenants;
        this.applier = applier;
        this.pending = pending;
    }

    @Scheduled(cron = "${mep.jobs.integration-results.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> {
            long[] applied = {0};
            int[] failed = {0};
            tenants.forEachActive(tenant -> scope.callInTenant(tenant, "job:" + NAME, Set.of(), () -> {
                for (UUID result : pending.next()) {
                    try {
                        if (apply(result)) {
                            applied[0]++;
                        }
                    } catch (RuntimeException e) {
                        failed[0]++;
                        log.error("Áp kết quả tích hợp {} lỗi, thử lại ở lần chạy sau", result, e);
                    }
                }
                return true;
            }));
            if (failed[0] > 0) {
                throw new IllegalStateException(
                        failed[0] + " kết quả tích hợp áp lỗi, " + applied[0] + " kết quả đã áp");
            }
            return applied[0];
        });
    }

    private boolean apply(UUID result) {
        try {
            return applier.apply(result);
        } catch (BusinessException e) {
            log.warn("Kết quả tích hợp {} không áp được: {}", result, String.valueOf(e.getMessage()));
            applier.discard(result, String.valueOf(e.getMessage()));
            return true;
        }
    }

    /** Đọc danh sách kết quả chưa áp trong transaction riêng, ngắn. */
    @Component
    @Profile("worker")
    static class PendingResults {

        private final IntegrationJobStore store;

        PendingResults(IntegrationJobStore store) {
            this.store = store;
        }

        @Transactional(readOnly = true)
        List<UUID> next() {
            return store.unappliedResults(BATCH_SIZE);
        }
    }
}
