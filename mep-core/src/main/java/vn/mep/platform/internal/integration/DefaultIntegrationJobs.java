package vn.mep.platform.internal.integration;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.IntegrationJobs;

/** Cài {@link IntegrationJobs}: ghi việc vào {@code plt.integration_job} trong transaction của chứng từ (ADR 0049). */
@Component
class DefaultIntegrationJobs implements IntegrationJobs {

    private final IntegrationJobStore store;
    private final IntegrationHandlerRegistry handlers;
    private final PlatformJson json;

    DefaultIntegrationJobs(IntegrationJobStore store, IntegrationHandlerRegistry handlers, PlatformJson json) {
        this.store = store;
        this.handlers = handlers;
        this.json = json;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID create(String jobType, String sourceDocType, UUID sourceDocId, Object payload) {
        handlers.require(jobType);
        return store.insert(jobType, sourceDocType, sourceDocId, json.write(payload));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID resend(UUID jobId, Object payload) {
        IntegrationJobStore.JobRef job =
                store.lock(jobId).orElseThrow(() -> new IllegalStateException("Không có việc tích hợp " + jobId));
        if (job.status() != IntegrationJobStatus.FAILED || store.hasUnappliedResult(jobId)) {
            throw new BusinessException(
                    CommonErrorCode.CONFLICT, "Trạng thái gửi ra hệ thống ngoài vừa đổi; tải lại rồi thử lại.");
        }
        if (store.hasResult(jobId)) {
            return create(job.jobType(), job.sourceDocType(), job.sourceDocId(), payload);
        }
        store.requeue(jobId);
        return jobId;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockRejected(UUID jobId) {
        IntegrationJobStore.JobRef job =
                store.lock(jobId).orElseThrow(() -> new IllegalStateException("Không có việc tích hợp " + jobId));
        return job.status() == IntegrationJobStatus.FAILED && store.hasAppliedRejection(jobId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> rejected(Collection<UUID> jobIds) {
        return jobIds.isEmpty() ? Set.of() : store.rejected(jobIds);
    }
}
