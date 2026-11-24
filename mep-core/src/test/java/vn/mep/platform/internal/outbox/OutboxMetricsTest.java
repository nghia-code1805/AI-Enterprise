package vn.mep.platform.internal.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;
import vn.mep.testsupport.MutableClock;

/**
 * Số liệu outbox: chuỗi của mọi handler đã đăng ký có ngay từ lúc khởi động, và tuổi sự kiện cũ nhất tính theo đồng hồ lúc
 * scrape (không đứng yên khi worker không quét nữa).
 */
class OutboxMetricsTest {

    private static final Instant NOW = Instant.parse("2026-05-01T08:00:00Z");

    private final MutableClock clock = new MutableClock(NOW, ZoneOffset.UTC);
    private final MeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void handlerRunSeriesExistAtStartupForEveryRegisteredHandler() {
        new OutboxMetrics(
                registry,
                clock,
                new OutboxHandlerRegistry(
                        List.of(handler("ke-toan", "tst.SampleApproved"), handler("kho-hang", "tst.StockMoved"))));

        for (String handler : List.of("ke-toan", "kho-hang")) {
            for (String result : List.of("success", "failure")) {
                assertThat(registry.get("mep.outbox.handler.runs")
                                .tag("handler", handler)
                                .tag("result", result)
                                .counter()
                                .count())
                        .as("%s/%s", handler, result)
                        .isZero();
            }
        }
    }

    @Test
    void handlerRunCountersIncrementPerResult() {
        OutboxMetrics metrics = new OutboxMetrics(
                registry, clock, new OutboxHandlerRegistry(List.of(handler("ke-toan", "tst.SampleApproved"))));

        metrics.recordHandlerRun("ke-toan", true);
        metrics.recordHandlerRun("ke-toan", true);
        metrics.recordHandlerRun("ke-toan", false);

        assertThat(counter("ke-toan", "success")).isEqualTo(2.0);
        assertThat(counter("ke-toan", "failure")).isEqualTo(1.0);
    }

    @Test
    void oldestAgeFollowsTheClockBetweenScans() {
        OutboxMetrics metrics = new OutboxMetrics(registry, clock, new OutboxHandlerRegistry(List.of()));
        assertThat(age()).isZero();

        metrics.updateBacklog(new OutboxStats(5, 1, NOW.minusSeconds(90)));
        assertThat(age()).isEqualTo(90.0);

        // Không có lần quét nào nữa (worker kẹt): gauge vẫn tăng theo đồng hồ.
        clock.advance(Duration.ofMinutes(10));
        assertThat(age()).isEqualTo(690.0);
        assertThat(registry.get("mep.outbox.events")
                        .tag("status", "pending")
                        .gauge()
                        .value())
                .isEqualTo(5.0);
        assertThat(registry.get("mep.outbox.events")
                        .tag("status", "failed")
                        .gauge()
                        .value())
                .isEqualTo(1.0);

        // Hết tồn đọng: về 0, và không âm khi đồng hồ lùi.
        metrics.updateBacklog(new OutboxStats(0, 1, null));
        assertThat(age()).isZero();
        metrics.updateBacklog(new OutboxStats(1, 0, clock.instant().plusSeconds(30)));
        assertThat(age()).isZero();
    }

    private double age() {
        return registry.get("mep.outbox.pending.oldest.age").gauge().value();
    }

    private double counter(String handler, String result) {
        return registry.get("mep.outbox.handler.runs")
                .tag("handler", handler)
                .tag("result", result)
                .counter()
                .count();
    }

    private static OutboxHandler<String> handler(String name, String eventType) {
        return new OutboxHandler<>() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String eventType() {
                return eventType;
            }

            @Override
            public Class<String> payloadType() {
                return String.class;
            }

            @Override
            public Set<String> permissions() {
                return Set.of();
            }

            @Override
            public void handle(OutboxMessage message, String payload) {}
        };
    }
}
