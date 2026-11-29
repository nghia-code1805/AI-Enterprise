package vn.mep.platform.internal.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.mep.testsupport.MutableClock;

/**
 * {@link OutboxPoller}: lỗi của một lần quét không làm poller chết (lần quét sau vẫn chạy) và không chỉ nằm ở log: bộ đếm
 * {@code mep.outbox.scan.errors} tăng để cảnh báo thấy được.
 */
class OutboxPollerTest {

    private final OutboxProcessor processor = mock(OutboxProcessor.class);
    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final OutboxMetrics metrics = new OutboxMetrics(
            registry,
            new MutableClock(Instant.parse("2026-05-01T08:00:00Z"), ZoneOffset.UTC),
            new OutboxHandlerRegistry(List.of()));
    private final OutboxPoller poller = new OutboxPoller(processor, metrics);

    @Test
    void scanErrorSeriesExistsFromStartupAtZero() {
        assertThat(registry.get("mep.outbox.scan.errors").counter().count()).isZero();
    }

    @Test
    void failedScanIsCountedAndTheNextScanStillRuns() {
        when(processor.processBatch())
                .thenThrow(new IllegalStateException("mất kết nối"))
                .thenReturn(0);

        poller.poll();
        poller.poll();

        assertThat(registry.get("mep.outbox.scan.errors").counter().count()).isEqualTo(1.0);
        verify(processor, times(2)).processBatch();
    }

    @Test
    void successfulScanDoesNotCountAnError() {
        when(processor.processBatch()).thenReturn(3);

        poller.poll();

        assertThat(registry.get("mep.outbox.scan.errors").counter().count()).isZero();
    }
}
