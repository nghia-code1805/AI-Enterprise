package vn.mep.platform.internal.integration;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.integration.IntegrationJobStore.JobRef;
import vn.mep.platform.internal.integration.IntegrationJobStore.StoredResult;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.kernel.IntegrationResultHandler;
import vn.mep.platform.kernel.IntegrationResultHandler.Outcome;

/**
 * Áp kết quả tích hợp vào chứng từ nguồn qua {@link IntegrationResultHandler}, mỗi kết quả một transaction dưới tenant của việc: đổi
 * chứng từ, đánh dấu đã áp và trạng thái việc cùng ghi hoặc cùng mất. Gọi từ job của worker.
 */
@Component
class IntegrationResultApplier {

    private final IntegrationJobStore store;
    private final IntegrationHandlerRegistry handlers;
    private final PlatformJson json;

    IntegrationResultApplier(IntegrationJobStore store, IntegrationHandlerRegistry handlers, PlatformJson json) {
        this.store = store;
        this.handlers = handlers;
        this.json = json;
    }

    /** Áp một kết quả; {@code false} khi nó đã được áp (worker khác).  */
    @Transactional
    boolean apply(UUID resultId) {
        StoredResult result = store.lockUnapplied(resultId).orElse(null);
        if (result == null) {
            return false;
        }
        JobRef job = requireJob(result.jobId());
        Outcome outcome = result.succeeded() ? Outcome.SUCCEEDED : Outcome.REJECTED;
        call(handlers.require(job.jobType()), job, outcome, result);
        store.markApplied(resultId);
        store.finish(
                job.id(),
                result.succeeded() ? IntegrationJobStatus.SUCCEEDED : IntegrationJobStatus.FAILED,
                result.error());
        return true;
    }

    /** Kết quả không áp được vì lỗi nghiệp vụ: đánh dấu đã áp để không thử lại, việc thành {@code FAILED} kèm lý do. */
    @Transactional
    void discard(UUID resultId, String reason) {
        store.lockUnapplied(resultId).ifPresent(result -> {
            store.markApplied(resultId);
            store.finish(result.jobId(), IntegrationJobStatus.FAILED, reason);
        });
    }

    /**
     * Hết số lần gửi mà gateway chưa xác nhận: báo chứng từ nguồn và đặt việc {@code FAILED}. Kết quả đã về trong lúc đó (gateway thật
     * ra đã nhận) thì để job áp kết quả xử lý.
     */
    @Transactional
    void undelivered(UUID jobId, String error) {
        JobRef job = requireJob(jobId);
        if (job.status() != IntegrationJobStatus.SENDING) {
            return;
        }
        if (store.hasResult(jobId)) {
            store.markSent(jobId);
            return;
        }
        call(
                handlers.require(job.jobType()),
                job,
                Outcome.UNDELIVERED,
                new StoredResult(jobId, false, error, null, null, null));
        store.finish(jobId, IntegrationJobStatus.FAILED, error);
    }

    private JobRef requireJob(UUID jobId) {
        return store.lock(jobId).orElseThrow(() -> new IllegalStateException("Không có việc tích hợp " + jobId));
    }

    private <D> void call(IntegrationResultHandler<D> handler, JobRef job, Outcome outcome, StoredResult result) {
        @Nullable String raw = result.data();
        @Nullable D data = raw == null ? null : json.read(raw, handler.dataType());
        handler.apply(new IntegrationResultHandler.Result<>(
                job.id(), job.sourceDocId(), outcome, result.error(), data, result.document(), result.sha256()));
    }
}
