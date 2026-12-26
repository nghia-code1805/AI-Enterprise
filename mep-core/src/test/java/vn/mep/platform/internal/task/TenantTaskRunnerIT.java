package vn.mep.platform.internal.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.kernel.ScheduledTenantTask;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;

/** Việc theo lịch chạy từng doanh nghiệp, từng lô (ADR 0064): một doanh nghiệp lỗi không chặn doanh nghiệp khác. */
@MepWorkerIntegrationTest
class TenantTaskRunnerIT {

    @Autowired
    TenantTaskRunner tasks;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext context;

    @Test
    void aFailingTenantIsSkippedAndTheRunIsReportedAsFailed() {
        UUID before = TenantFixtures.newTenant();
        UUID broken = TenantFixtures.newTenant();
        UUID after = TenantFixtures.newTenant();
        Map<UUID, Integer> batches = new ConcurrentHashMap<>();
        String name = "thu-loi-" + suffix();
        tasks.run(task(name, () -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            UUID tenant = TenantContext.requireTenantId();
            if (tenant.equals(broken)) {
                throw new IllegalStateException("hỏng");
            }
            return batches.merge(tenant, 1, Integer::sum) <= 3 ? 1 : 0;
        }));
        assertThat(batches).containsEntry(before, 4).containsEntry(after, 4).doesNotContainKey(broken);
        assertThat(statusOf(name)).containsExactly("FAILED");
    }

    @Test
    void aTaskThatNeverEndsStopsAtTheBatchLimit() {
        UUID tenant = TenantFixtures.newTenant();
        AtomicReference<Integer> calls = new AtomicReference<>(0);
        String name = "thu-lo-" + suffix();
        tasks.run(task(name, () -> {
            if (!TenantContext.requireTenantId().equals(tenant)) {
                return 0;
            }
            calls.updateAndGet(n -> n + 1);
            return 1;
        }));
        assertThat(calls.get()).isEqualTo(TenantTaskRunner.MAX_BATCHES);
        assertThat(statusOf(name)).containsExactly("SUCCEEDED");
    }

    /** Tên việc đi vào cấu hình ({@code mep.jobs.<tên>.cron}) nên đổi tên là đổi cấu hình của người vận hành. */
    @Test
    void theModulesDeclareTheseTasks() {
        assertThat(context.getBeansOfType(ScheduledTenantTask.class).values())
                .extracting(ScheduledTenantTask::name)
                .containsExactlyInAnyOrder(
                        "capacity-days", "maintenance-due-orders", "station-purge", "time-punch-purge");
    }

    private List<String> statusOf(String name) {
        return jdbc.sql("select status from plt.job_run where job_name = :name")
                .param("name", name)
                .query(String.class)
                .list();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private interface Batch {
        int run();
    }

    private static ScheduledTenantTask task(String name, Batch batch) {
        return new ScheduledTenantTask() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Set<String> permissions() {
                return Set.of();
            }

            @Override
            public int runBatch() {
                return batch.run();
            }
        };
    }
}
