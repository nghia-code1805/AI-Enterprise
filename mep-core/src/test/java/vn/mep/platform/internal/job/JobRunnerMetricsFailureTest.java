package vn.mep.platform.internal.job;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import vn.mep.testsupport.MutableClock;

/**
 * Lỗi của registry số liệu không được che lỗi của chính job hay để {@code plt.job_run} ở {@code RUNNING}: bookkeeping
 * ({@code job_run}) chạy trước, số liệu chạy sau và chỉ log {@code WARN} khi hỏng.
 */
class JobRunnerMetricsFailureTest {

    private final WorkerScope scope = mock(WorkerScope.class);
    private final JobRunStore store = mock(JobRunStore.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-05-01T08:00:00Z"), ZoneOffset.UTC);
    private final MeterRegistry brokenRegistry = mock(MeterRegistry.class, invocation -> {
        throw new IllegalStateException("registry hỏng");
    });
    private final JobRunner runner = new JobRunner(scope, store, clock, brokenRegistry);
    private final UUID runId = UUID.randomUUID();

    @SuppressWarnings("unchecked")
    private void givenScopeRunsTheWork() {
        when(scope.callGlobal(anyString(), any(), any())).thenAnswer(invocation -> {
            Supplier<Object> action = invocation.getArgument(2);
            return action.get();
        });
        when(store.start(anyString(), anyString(), any(), any())).thenReturn(runId);
    }

    @Test
    void failingJobIsStillRecordedInJobRunWhenTheRegistryIsBroken() {
        givenScopeRunsTheWork();

        assertThatCode(() -> runner.run("probe", Set.of(), () -> {
                    throw new IllegalStateException("job hỏng");
                }))
                .doesNotThrowAnyException();

        verify(store).fail(eq(runId), any(), any());
    }

    @Test
    void succeedingJobIsStillRecordedInJobRunWhenTheRegistryIsBroken() {
        givenScopeRunsTheWork();

        runner.run("probe", Set.of(), () -> 5L);

        verify(store).succeed(eq(runId), any(), anyLong());
    }
}
