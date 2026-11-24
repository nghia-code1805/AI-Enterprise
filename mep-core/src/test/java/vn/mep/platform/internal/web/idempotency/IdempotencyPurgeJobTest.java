package vn.mep.platform.internal.web.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.job.JobRunner;

/**
 * Vòng lặp của {@link IdempotencyPurgeJob}: dọn từng lô tới khi lô trả về ít hơn cỡ lô, tối đa 100 lô một lần chạy, trả
 * tổng số đã xóa. {@code JobRunner} và {@code IdempotencyStore} là mock; phần nối với database và ShedLock do
 * {@code WorkerProfileIT} kiểm.
 */
class IdempotencyPurgeJobTest {

    private static final Instant NOW = Instant.parse("2026-11-24T10:00:00Z");
    private static final int BATCH = 1000;

    private final JobRunner runner = mock(JobRunner.class);
    private final IdempotencyStore store = mock(IdempotencyStore.class);
    private final IdempotencyPurgeJob job =
            new IdempotencyPurgeJob(runner, store, Clock.fixed(NOW, ZoneOffset.UTC), BATCH);

    /** Chạy ngay phần việc job gửi cho {@code JobRunner} và giữ lại số đếm nó trả. */
    private AtomicReference<Long> runJobAndCaptureProcessedCount() {
        AtomicReference<Long> processed = new AtomicReference<>();
        doAnswer(invocation -> {
                    Supplier<Long> work = invocation.getArgument(2);
                    processed.set(work.get());
                    return null;
                })
                .when(runner)
                .run(eq("idempotency-purge"), eq(Set.of()), any());
        job.run();
        return processed;
    }

    @Test
    void stopsAtFirstPartialBatchAndReturnsTheTotal() {
        when(store.purgeExpired(NOW, BATCH)).thenReturn(1000, 1000, 300);

        AtomicReference<Long> processed = runJobAndCaptureProcessedCount();

        assertThat(processed.get()).isEqualTo(2300L);
        verify(store, times(3)).purgeExpired(NOW, BATCH);
    }

    @Test
    void doesOneCallWhenNothingIsExpired() {
        when(store.purgeExpired(NOW, BATCH)).thenReturn(0);

        AtomicReference<Long> processed = runJobAndCaptureProcessedCount();

        assertThat(processed.get()).isZero();
        verify(store, times(1)).purgeExpired(NOW, BATCH);
    }

    @Test
    void stopsAfterAtMost100BatchesEvenIfEveryBatchIsFull() {
        when(store.purgeExpired(NOW, BATCH)).thenReturn(BATCH);

        AtomicReference<Long> processed = runJobAndCaptureProcessedCount();

        assertThat(processed.get()).isEqualTo(100L * BATCH);
        verify(store, times(100)).purgeExpired(NOW, BATCH);
    }

    @Test
    void doesNothingUntilTheJobRunnerRunsTheWork() {
        job.run();

        verify(store, times(0)).purgeExpired(any(), anyInt());
        verify(runner).run(eq("idempotency-purge"), eq(Set.of()), any());
    }
}
