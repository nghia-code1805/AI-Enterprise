package vn.mep.reporting.internal.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ReportingQueries;
import vn.mep.platform.kernel.ReportingUnavailableException;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.reporting.internal.ReportingErrorCode;

/** Bộ nhớ 15 giây: khóa tách theo doanh nghiệp và quyền, gộp câu hỏi trùng, không giữ lỗi (ADR 0060). */
class ReportReaderTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final ReportScope ALL = new ReportScope(null, true);

    private record Month(int value) {}

    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicLong nanos = new AtomicLong();

    /** Nguồn giả: mỗi lần đọc tăng số đếm và trả chính số đếm. */
    private volatile Runnable beforeRead = () -> {};

    private final ReportReader reader = new ReportReader(
            new ReportingQueries() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> Snapshot<T> read(Function<JdbcClient, T> query) {
                    int count = reads.incrementAndGet();
                    beforeRead.run();
                    return (Snapshot<T>) new Snapshot<>(count, Instant.EPOCH);
                }
            },
            new ReportCacheProperties(Duration.ofSeconds(15), 10),
            nanos::get);

    @Test
    void repeatsWithinFifteenSecondsReuseTheResult() {
        assertThat(ask(TENANT, ALL, new Month(1))).isEqualTo(1);
        assertThat(ask(TENANT, ALL, new Month(1))).isEqualTo(1);

        nanos.addAndGet(Duration.ofSeconds(16).toNanos());
        assertThat(ask(TENANT, ALL, new Month(1))).isEqualTo(2);
    }

    @Test
    void tenantScopeCostVisibilityAndParametersEachHaveTheirOwnResult() {
        UUID unit = UUID.randomUUID();
        assertThat(ask(TENANT, ALL, new Month(1))).isEqualTo(1);
        assertThat(ask(UUID.randomUUID(), ALL, new Month(1))).isEqualTo(2);
        assertThat(ask(TENANT, new ReportScope(null, false), new Month(1))).isEqualTo(3);
        assertThat(ask(TENANT, new ReportScope(Set.of(unit), true), new Month(1)))
                .isEqualTo(4);
        assertThat(ask(TENANT, ALL, new Month(2))).isEqualTo(5);
        assertThat(ask(TENANT, new ReportScope(Set.of(unit), true), new Month(1)))
                .isEqualTo(4);
    }

    @Test
    void concurrentQuestionsRunOneQuery() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        beforeRead = () -> {
            started.countDown();
            await(release);
        };

        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> ask(TENANT, ALL, new Month(1)));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> ask(TENANT, ALL, new Month(1)));
        release.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(reads).hasValue(1);
    }

    @Test
    void unavailableSourceBecomesA503AndIsNotRemembered() {
        beforeRead = () -> {
            throw new ReportingUnavailableException("tắt", null);
        };
        assertThatThrownBy(() -> ask(TENANT, ALL, new Month(1))).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(ReportingErrorCode.UNAVAILABLE);
            assertThat(e.errorCode().httpStatus()).isEqualTo(503);
        });

        beforeRead = () -> {};
        assertThat(ask(TENANT, ALL, new Month(1))).isEqualTo(2);
    }

    private int ask(UUID tenant, ReportScope scope, Month month) {
        return TenantContext.callAs(
                tenant,
                TenantContext.SYSTEM_USER_ID,
                () -> reader.<Integer>read("thu", scope, month, jdbc -> 0).value());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
