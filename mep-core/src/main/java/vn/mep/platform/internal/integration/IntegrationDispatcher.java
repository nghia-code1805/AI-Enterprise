package vn.mep.platform.internal.integration;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.integration.IntegrationJobStore.ClaimedJob;
import vn.mep.platform.internal.integration.IntegrationJobStore.JobCount;

/** Các transaction ngắn quanh một lần gọi gateway: nhận việc trước khi gọi, ghi kết quả gửi sau khi gọi (ADR 0049). */
@Component
@Profile("worker")
class IntegrationDispatcher {

    /** Số lần gửi tối đa trước khi việc thành {@code FAILED}. */
    static final int MAX_ATTEMPTS = 6;

    /** Việc ở {@code SENDING} quá lâu như vậy là kẹt (worker chết giữa chừng). */
    static final Duration LEASE = Duration.ofMinutes(10);

    private static final List<Duration> BACKOFF =
            List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30));

    private final IntegrationJobStore store;
    private final Clock clock;

    IntegrationDispatcher(IntegrationJobStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Transactional
    Optional<ClaimedJob> claimNext() {
        return store.claimNext(clock.instant().plus(LEASE));
    }

    @Transactional(readOnly = true)
    boolean hasDue() {
        return store.hasDue();
    }

    @Transactional
    void sent(UUID jobId) {
        store.markSent(jobId);
    }

    @Transactional
    void retryLater(ClaimedJob job, String error) {
        store.markRetry(job.id(), error, clock.instant().plus(backoff(job.attempts())));
    }

    /** Báo chứng từ nguồn không được vì lỗi nghiệp vụ: chỉ đóng việc. */
    @Transactional
    void giveUp(UUID jobId, String error) {
        store.finish(jobId, IntegrationJobStatus.FAILED, error);
    }

    @Transactional(readOnly = true)
    List<JobCount> counts() {
        return store.counts();
    }

    /** Nghỉ sau lần gửi thứ {@code attempts}: 1, 5 rồi 30 phút. */
    static Duration backoff(int attempts) {
        return BACKOFF.get(Math.min(Math.max(attempts, 1), BACKOFF.size()) - 1);
    }
}
