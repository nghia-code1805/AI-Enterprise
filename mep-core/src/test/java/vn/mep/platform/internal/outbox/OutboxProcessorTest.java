package vn.mep.platform.internal.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.testsupport.MutableClock;

/**
 * Các nhánh của {@link OutboxProcessor} mà đua luồng thật không dựng lại được một cách xác định, kiểm bằng mock của
 * {@link OutboxStore}, {@link WorkerScope} và {@link TransactionTemplate} (phần nối với PostgreSQL thật do
 * {@code OutboxProcessorIT} kiểm): handler đã xong ở worker khác thì lần ghi thất bại không đếm, lần quét luôn làm mới số
 * liệu dù {@code claim} rỗng hay lỗi, mỗi sự kiện dùng một traceId cho mọi bước, hết thời gian chờ khóa chỉ log {@code WARN}.
 */
class OutboxProcessorTest {

    private static final Instant NOW = Instant.parse("2026-05-01T08:00:00Z");
    private static final String EVENT_TYPE = "tst.SampleVoucherApproved";

    private final OutboxStore store = mock(OutboxStore.class);
    private final WorkerScope scope = mock(WorkerScope.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final MutableClock clock = new MutableClock(NOW, ZoneOffset.UTC);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final StubHandler handler = new StubHandler();
    private final OutboxHandlerRegistry registry = new OutboxHandlerRegistry(List.of(handler));
    private final OutboxProcessor processor = new OutboxProcessor(
            store,
            registry,
            scope,
            tx,
            new PlatformJson(),
            clock,
            new OutboxProperties(
                    Duration.ofSeconds(3),
                    100,
                    10,
                    Duration.ofSeconds(10),
                    Duration.ofHours(1),
                    Duration.ofDays(7),
                    10_000),
            new OutboxMetrics(meters, clock, registry));

    private final UUID eventId = UUID.randomUUID();
    private final UUID tenantId = UUID.randomUUID();
    private final Logger processorLog = (Logger) LoggerFactory.getLogger(OutboxProcessor.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void wireMocks() {
        // Chạy ngay phần việc trong phạm vi/transaction giả: các khẳng định nằm ở lời gọi vào OutboxStore.
        when(scope.callInTenant(any(), anyString(), any(), any())).thenAnswer(invocation -> {
            Supplier<Object> action = invocation.getArgument(3);
            return action.get();
        });
        when(tx.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<Object> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        when(store.stats(any())).thenReturn(new OutboxStats(0, 0, null));
        logs.start();
        processorLog.addAppender(logs);
    }

    @AfterEach
    void detachLog() {
        processorLog.detachAppender(logs);
        MDC.remove(TraceIds.MDC_KEY);
    }

    // --- Ghi thất bại ---

    /**
     * Worker khác đã chạy xong chính handler này giữa lúc transaction của ta rollback và lúc ghi thất bại: lần thất bại đó
     * không còn đúng, nên không đếm và không dời hẹn (guard {@code isHandled} ở {@code writeFailure}).
     */
    @Test
    void failureIsNotRecordedWhenAnotherWorkerAlreadyHandledThePair() {
        givenDueEvent(null);
        handler.failWith(new IllegalStateException("boom"));
        when(store.isHandled(eventId, handler.name())).thenReturn(false, true);
        when(store.lockPendingAttempts(eventId)).thenReturn(OptionalInt.of(3));

        processor.processBatch();

        verify(store, never())
                .recordFailure(any(), anyInt(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any(), any());
    }

    @Test
    void failureIsRecordedWithTheNextAttemptAndBackoff() {
        givenDueEvent(null);
        handler.failWith(new IllegalStateException("boom"));
        when(store.isHandled(eventId, handler.name())).thenReturn(false);
        when(store.lockPendingAttempts(eventId)).thenReturn(OptionalInt.of(3));

        processor.processBatch();

        // Lần thất bại thứ 4 chờ 10s × 2^3 = 80s; chưa chạm max-attempts (10) nên vẫn PENDING.
        verify(store)
                .recordFailure(
                        eq(eventId),
                        eq(4),
                        eq(false),
                        eq(NOW.plusSeconds(80)),
                        org.mockito.ArgumentMatchers.contains("IllegalStateException: boom"),
                        eq(NOW));
    }

    // --- Số liệu và lần quét ---

    @Test
    void backlogIsRefreshedEvenWhenNothingIsDue() {
        when(store.claim(any(), anyInt())).thenReturn(List.of());
        when(store.stats(any())).thenReturn(new OutboxStats(7, 3, NOW.minusSeconds(90)));

        assertThat(processor.processBatch()).isZero();

        assertThat(gauge("pending")).isEqualTo(7.0);
        assertThat(gauge("failed")).isEqualTo(3.0);
        assertThat(meters.get("mep.outbox.pending.oldest.age").gauge().value()).isEqualTo(90.0);
    }

    @Test
    void backlogIsStillRefreshedWhenClaimFails() {
        when(store.claim(any(), anyInt())).thenThrow(new DataAccessResourceFailureException("mất kết nối"));
        when(store.stats(any())).thenReturn(new OutboxStats(4, 1, NOW.minusSeconds(10)));

        // Lỗi liệt kê được log rồi bỏ qua: lần quét không ném lỗi và vẫn làm mới số liệu.
        assertThat(processor.processBatch()).isZero();

        assertThat(gauge("pending")).isEqualTo(4.0);
        assertThat(gauge("failed")).isEqualTo(1.0);
        assertThat(errors()).hasSize(1);
    }

    /**
     * {@code processBatch} nuốt lỗi liệt kê (để gauge vẫn được làm mới) nên lỗi không bao giờ tới {@code catch} của poller:
     * chính bộ xử lý phải đếm, nếu không {@code mep.outbox.scan.errors} đứng ở 0 đúng lúc database sập. Lần quét sau vẫn chạy.
     */
    @Test
    void failedClaimIsCountedOnceAndTheNextScanStillRuns() {
        when(store.claim(any(), anyInt()))
                .thenThrow(new DataAccessResourceFailureException("mất kết nối"))
                .thenReturn(List.of());
        when(store.stats(any())).thenReturn(new OutboxStats(0, 0, null));

        processor.processBatch();
        assertThat(scanErrors()).isEqualTo(1.0);

        processor.processBatch();
        assertThat(scanErrors()).as("lần quét thành công không đếm thêm").isEqualTo(1.0);
        verify(store, org.mockito.Mockito.times(2)).claim(any(), anyInt());
    }

    /** Gauge đứng yên vì {@code stats} lỗi cũng là một lần quét hỏng, đếm vào cùng bộ đếm. */
    @Test
    void failedStatsRefreshIsCountedOnce() {
        when(store.claim(any(), anyInt())).thenReturn(List.of());
        when(store.stats(any())).thenThrow(new DataAccessResourceFailureException("mất kết nối"));

        processor.processBatch();

        assertThat(scanErrors()).isEqualTo(1.0);
    }

    /** Database sập thì cả liệt kê lẫn làm mới số liệu đều lỗi, nhưng đó vẫn là một lần quét hỏng. */
    @Test
    void scanWhereClaimAndStatsBothFailIsCountedOnce() {
        when(store.claim(any(), anyInt())).thenThrow(new DataAccessResourceFailureException("mất kết nối"));
        when(store.stats(any())).thenThrow(new DataAccessResourceFailureException("mất kết nối"));

        processor.processBatch();

        assertThat(scanErrors()).isEqualTo(1.0);
    }

    @Test
    void healthyScanIsNotCountedAsAnError() {
        when(store.claim(any(), anyInt())).thenReturn(List.of());

        processor.processBatch();

        assertThat(scanErrors()).isZero();
    }

    private double scanErrors() {
        return meters.get(OutboxMetrics.METRIC_SCAN_ERRORS).counter().count();
    }

    // --- traceId ---

    @Test
    void eventWithoutTraceIdUsesOneGeneratedTraceIdForEveryStepAndLogLine() {
        givenDueEvent(null);
        List<String> seen = new ArrayList<>();
        handler.onHandle(() -> seen.add(MDC.get(TraceIds.MDC_KEY)));
        handler.failWith(new IllegalStateException("boom"));
        when(store.lockPendingAttempts(eventId)).thenReturn(OptionalInt.of(0));
        captureTraceIdOnCall(
                seen,
                store.recordFailure(any(), anyInt(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any(), any()),
                false);

        processor.processBatch();

        // Handler và ghi thất bại cùng một traceId (sinh riêng cho sự kiện), dạng 32 hex.
        assertThat(seen).hasSize(2);
        assertThat(seen.get(0)).matches("[0-9a-f]{32}").isEqualTo(seen.get(1));
        assertThat(logs.list)
                .extracting(event -> event.getMDCPropertyMap().get(TraceIds.MDC_KEY))
                .containsOnly(seen.get(0));
        assertThat(errors()).isEmpty();
        // Luồng gọi không bị để lại MDC của sự kiện.
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
    }

    @Test
    void eventTraceIdIsUsedForEveryStepOfTheEvent() {
        String requestTrace = "0123456789abcdef0123456789abcdef";
        givenDueEvent(requestTrace);
        List<String> seen = new ArrayList<>();
        handler.onHandle(() -> seen.add(MDC.get(TraceIds.MDC_KEY)));
        when(store.isHandled(eventId, handler.name())).thenReturn(false);
        captureTraceIdOnCall(seen, store.markDoneIfComplete(any(), any(), any()), Optional.empty());

        processor.processBatch();

        assertThat(seen).containsExactly(requestTrace, requestTrace);
        assertThat(errors()).isEmpty();
    }

    // --- Hết thời gian chờ khóa ---

    @Test
    void lockTimeoutWhileRecordingAFailureLogsWarnNotError() {
        givenDueEvent(null);
        handler.failWith(new IllegalStateException("boom"));
        when(store.isHandled(eventId, handler.name())).thenReturn(false);
        when(store.lockPendingAttempts(eventId))
                .thenThrow(new CannotAcquireLockException(
                        "khóa", new SQLException("canceling statement due to lock timeout", "55P03")));

        processor.processBatch();

        assertThat(errors()).isEmpty();
        assertThat(logs.list)
                .filteredOn(event -> event.getLevel() == Level.WARN)
                .anySatisfy(event -> assertThat(event.getFormattedMessage()).contains("hết thời gian chờ khóa"));
    }

    @Test
    void otherErrorWhileRecordingAFailureStillLogsError() {
        givenDueEvent(null);
        handler.failWith(new IllegalStateException("boom"));
        when(store.isHandled(eventId, handler.name())).thenReturn(false);
        when(store.lockPendingAttempts(eventId)).thenThrow(new DataAccessResourceFailureException("mất kết nối"));

        processor.processBatch();

        assertThat(errors()).isNotEmpty();
    }

    // --- Tiện ích ---

    private void givenDueEvent(@Nullable String traceId) {
        when(store.claim(any(), anyInt())).thenReturn(List.of(new OutboxCandidate(eventId, tenantId, EVENT_TYPE)));
        when(store.lockDue(eq(eventId), any()))
                .thenReturn(Optional.of(new LockedEvent(
                        eventId,
                        tenantId,
                        EVENT_TYPE,
                        "tst.sample_voucher",
                        UUID.randomUUID(),
                        NOW,
                        traceId,
                        "\"nội dung\"")));
    }

    /** Khi lời gọi mock {@code call} xảy ra thì ghi MDC {@code traceId} vào {@code seen}, rồi trả {@code result}. */
    private static <T> void captureTraceIdOnCall(List<String> seen, @Nullable T call, T result) {
        when(call).thenAnswer(invocation -> {
            seen.add(MDC.get(TraceIds.MDC_KEY));
            return result;
        });
    }

    private double gauge(String status) {
        return meters.get("mep.outbox.events").tag("status", status).gauge().value();
    }

    private List<ILoggingEvent> errors() {
        return logs.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .toList();
    }

    /** Handler giả: lỗi theo yêu cầu, và gọi một hook (ghi MDC) mỗi lần chạy. */
    private static final class StubHandler implements OutboxHandler<String> {

        private final AtomicReference<@Nullable RuntimeException> failure = new AtomicReference<>();
        private final AtomicReference<Runnable> hook = new AtomicReference<>(() -> {});

        void failWith(RuntimeException error) {
            failure.set(error);
        }

        void onHandle(Runnable action) {
            hook.set(action);
        }

        @Override
        public String name() {
            return "ke-toan";
        }

        @Override
        public String eventType() {
            return EVENT_TYPE;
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
        public void handle(OutboxMessage message, String payload) {
            hook.get().run();
            RuntimeException error = failure.get();
            if (error != null) {
                throw error;
            }
        }
    }
}
