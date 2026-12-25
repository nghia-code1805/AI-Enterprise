package vn.mep.platform.internal.integration;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import vn.mep.platform.internal.integration.IntegrationJobStore.ClaimedJob;
import vn.mep.platform.internal.integration.IntegrationJobStore.JobCount;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.tenant.TenantSweep;
import vn.mep.platform.kernel.BusinessException;

/**
 * Gửi việc tích hợp đến hạn của mọi tenant sang integration-gateway (ADR 0049): nhận từng việc trong một transaction ngắn, gọi HTTP
 * ngoài transaction, ghi kết quả gửi trong transaction thứ hai. Gửi lỗi thì thử lại sau 1, 5, 30 phút, hết
 * {@value IntegrationDispatcher#MAX_ATTEMPTS} lần thì báo chứng từ nguồn ({@code UNDELIVERED}).
 * <p>
 * Lỗi nói rằng cả gateway đang hỏng (không với tới được, 5xx, 401, 403) thì dừng gửi ở lần chạy này: việc khác không tốn lượt thử, và
 * job không chờ timeout hàng loạt. Lần chạy đó là {@code FAILED} để cảnh báo job lỗi thấy được.
 */
@Component
@Profile("worker")
public class IntegrationDispatchJob {

    static final String NAME = "integration-dispatch";
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.integration-dispatch.lock-at-least-for:PT30S}";

    /** Số việc gửi tối đa mỗi lần chạy, để một lần chạy nằm gọn trong hạn khóa của job. */
    static final int MAX_PER_RUN = 200;

    private static final Set<Integer> JOB_SPECIFIC = Set.of(400, 404, 409, 413, 422);

    private static final Logger log = LoggerFactory.getLogger(IntegrationDispatchJob.class);

    private final JobRunner runner;
    private final WorkerScope scope;
    private final TenantSweep tenants;
    private final IntegrationDispatcher dispatcher;
    private final IntegrationResultApplier applier;
    private final GatewayClient gateway;
    private final IntegrationMetrics metrics;

    IntegrationDispatchJob(
            JobRunner runner,
            WorkerScope scope,
            TenantSweep tenants,
            IntegrationDispatcher dispatcher,
            IntegrationResultApplier applier,
            GatewayClient gateway,
            IntegrationMetrics metrics) {
        this.runner = runner;
        runner.register(NAME);
        this.scope = scope;
        this.tenants = tenants;
        this.dispatcher = dispatcher;
        this.applier = applier;
        this.gateway = gateway;
        this.metrics = metrics;
    }

    @Scheduled(cron = "${mep.jobs.integration-dispatch.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> {
            Progress progress = new Progress();
            List<JobCount> counts = new ArrayList<>();
            tenants.forEachActive(tenant -> {
                dispatch(tenant, progress);
                counts.addAll(inTenant(tenant, dispatcher::counts));
            });
            metrics.update(counts);
            if (progress.stopReason != null) {
                throw new IllegalStateException(progress.stopReason + "; đã gửi " + progress.sent + " việc");
            }
            return progress.sent;
        });
    }

    private void dispatch(UUID tenant, Progress progress) {
        if (!gateway.configured()) {
            if (progress.stopReason == null && inTenant(tenant, dispatcher::hasDue)) {
                progress.stopReason =
                        "Chưa đặt MEP_WORKER_CLIENT_SECRET nên không gửi được việc sang integration-gateway";
            }
            return;
        }
        while (progress.stopReason == null && progress.tried < MAX_PER_RUN) {
            Optional<ClaimedJob> claimed = inTenant(tenant, dispatcher::claimNext);
            if (claimed.isEmpty()) {
                return;
            }
            progress.tried++;
            send(tenant, claimed.get(), progress);
        }
    }

    private void send(UUID tenant, ClaimedJob job, Progress progress) {
        @Nullable RuntimeException failure = null;
        try {
            inTenant(tenant, () -> {
                gateway.send(tenant, job);
                return true;
            });
        } catch (RuntimeException e) {
            failure = e;
        }
        if (failure == null) {
            inTenant(tenant, () -> {
                dispatcher.sent(job.id());
                return true;
            });
            progress.sent++;
            return;
        }
        log.warn("Gửi việc tích hợp {} (lần {}) sang gateway lỗi", job.id(), job.attempts(), failure);
        String error = JobRunner.describe(failure);
        if (job.attempts() >= IntegrationDispatcher.MAX_ATTEMPTS) {
            undelivered(tenant, job, error);
        } else {
            inTenant(tenant, () -> {
                dispatcher.retryLater(job, error);
                return true;
            });
        }
        if (!(failure instanceof HttpClientErrorException client
                && JOB_SPECIFIC.contains(client.getStatusCode().value()))) {
            progress.stopReason =
                    "Integration-gateway không nhận việc (" + failure.getClass().getSimpleName() + ")";
        }
    }

    private void undelivered(UUID tenant, ClaimedJob job, String error) {
        inTenant(tenant, () -> {
            try {
                applier.undelivered(job.id(), error);
            } catch (BusinessException e) {
                dispatcher.giveUp(job.id(), String.valueOf(e.getMessage()));
            }
            return true;
        });
    }

    private <T> T inTenant(UUID tenant, Supplier<T> action) {
        return scope.callInTenant(tenant, "job:" + NAME, Set.of(), action);
    }

    /** Tiến độ của một lần chạy. */
    private static final class Progress {
        private int tried;
        private long sent;
        private @Nullable String stopReason;
    }
}
