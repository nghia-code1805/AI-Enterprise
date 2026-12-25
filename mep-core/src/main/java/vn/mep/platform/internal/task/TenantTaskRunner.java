package vn.mep.platform.internal.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.tenant.TenantSweep;
import vn.mep.platform.kernel.ScheduledTenantTask;

/**
 * Chạy một {@link ScheduledTenantTask} cho mọi doanh nghiệp đang hoạt động (ADR 0064): mỗi lô một transaction dưới tenant của nó, tối đa
 * {@value #MAX_BATCHES} lô mỗi doanh nghiệp mỗi lần chạy. Doanh nghiệp nào lỗi thì lô đó rollback và sang doanh nghiệp kế tiếp; cả lần chạy
 * là {@code FAILED} để cảnh báo "job thất bại" báo cho người trực.
 */
@Component
@Profile("worker")
public class TenantTaskRunner {

    static final int MAX_BATCHES = 100;

    private static final Logger log = LoggerFactory.getLogger(TenantTaskRunner.class);

    private final JobRunner runner;
    private final WorkerScope scope;
    private final TenantSweep tenants;
    private final TransactionTemplate transaction;

    TenantTaskRunner(JobRunner runner, WorkerScope scope, TenantSweep tenants, TransactionTemplate transaction) {
        this.runner = runner;
        this.scope = scope;
        this.tenants = tenants;
        this.transaction = transaction;
    }

    public void run(ScheduledTenantTask task) {
        String actor = "job:" + task.name();
        runner.run(task.name(), task.permissions(), () -> {
            long[] done = {0};
            int[] failed = {0};
            tenants.forEachActive(tenant -> scope.callInTenant(tenant, actor, task.permissions(), () -> {
                try {
                    for (int batch = 0; batch < MAX_BATCHES; batch++) {
                        Integer handled = transaction.execute(status -> task.runBatch());
                        if (handled == null || handled == 0) {
                            break;
                        }
                        done[0] += handled;
                    }
                } catch (RuntimeException e) {
                    failed[0]++;
                    log.error("Việc {} lỗi ở doanh nghiệp này, làm lại ở lần chạy sau", task.name(), e);
                }
                return true;
            }));
            if (failed[0] > 0) {
                throw new IllegalStateException(
                        "Việc " + task.name() + " lỗi ở " + failed[0] + " doanh nghiệp, đã làm " + done[0] + " việc");
            }
            return done[0];
        });
    }
}
