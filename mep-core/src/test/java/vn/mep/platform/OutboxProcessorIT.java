package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.outbox.OutboxCandidate;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.internal.outbox.OutboxPurgeJob;
import vn.mep.platform.internal.outbox.OutboxStore;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.sample.OutboxPairHandlerA;
import vn.mep.testsupport.sample.OutboxPairHandlerB;
import vn.mep.testsupport.sample.OutboxProbe;
import vn.mep.testsupport.sample.OutboxProbeHandler;
import vn.mep.testsupport.sample.OutboxProbePayload;
import vn.mep.testsupport.sample.OutboxSwallowHandler;

/**
 * Worker outbox trên PostgreSQL thật (ADR 0002, ADR 0017): mỗi cặp (sự kiện, handler) chạy một transaction dưới tenant của
 * sự kiện, lỗi thì thử lại có giãn cách rồi {@code FAILED}, handler đã xong không chạy lại, và nhiều bộ xử lý chạy cùng lúc
 * vẫn cho mỗi handler đúng một lần với mỗi sự kiện.
 * <p>
 * Mọi IT dùng chung một database và {@code processBatch} lấy mọi sự kiện đến hạn của mọi tenant, nên mỗi test dùng tenant
 * ngẫu nhiên, chỉ khẳng định về sự kiện của chính nó (không bao giờ về số dòng toàn bảng), và <b>xóa sự kiện của mình ở
 * {@code @AfterEach}</b>. Test dọn dùng mốc thời gian 1990–1991, trước mọi mốc mà test khác dùng ({@code OutboxStoreIT}
 * 1998–1999, {@code IdempotencyStoreIT} 2001), nên lần dọn (xóa sự kiện {@code DONE} cũ của <b>mọi</b> tenant) không bao giờ
 * chạm sự kiện của test khác; test số liệu đo độ lệch so với một lần quét làm mốc.
 */
@MepWorkerIntegrationTest
class OutboxProcessorIT {

    private static final Instant T0 = Instant.parse("2026-05-01T08:00:00Z");
    private static final String AGGREGATE_TYPE = "tst.sample_voucher";
    private static final String PURGE_TYPE = "tst.OutboxPurgeProbe";

    @Autowired
    OutboxProcessor processor;

    @Autowired
    ObservationRegistry observationRegistry;

    @Autowired
    OutboxPurgeJob purgeJob;

    @Autowired
    OutboxStore store;

    @Autowired
    PlatformApi platformApi;

    @Autowired
    OutboxProbe probe;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MeterRegistry meters;

    @Autowired
    Environment environment;

    /** Sự kiện test này đã tạo, để xóa ở {@link #deleteEventsOfThisTest()}. */
    private final List<Created> created = new ArrayList<>();

    private record Created(UUID tenantId, UUID eventId) {}

    private record EventRow(
            String status,
            int attempts,
            Instant availableAt,
            @Nullable String lastError,
            @Nullable Instant processedAt) {}

    @BeforeEach
    void resetProbe() {
        probe.reset();
    }

    @AfterEach
    void deleteEventsOfThisTest() {
        // outbox_handled xóa theo khóa ngoại cascade.
        for (Created event : created) {
            inTenant(
                    event.tenantId(),
                    () -> jdbc.sql("delete from plt.outbox_event where id = :id")
                            .param("id", event.eventId())
                            .update());
        }
    }

    @Test
    void handlerRunsUnderEventTenantWithDeclaredPermissions() {
        UUID tenant = UUID.randomUUID();
        UUID voucher = UUID.randomUUID();
        clock.setInstant(T0);
        String eventTrace = "0123456789abcdef0123456789abcdef";
        UUID eventId = publish(
                tenant,
                eventTrace,
                OutboxProbeHandler.EVENT_TYPE,
                new OutboxProbePayload(voucher, new BigDecimal("1500000.00")));

        // MDC của luồng gọi phải được trả lại nguyên vẹn sau khi worker chạy handler dưới traceId của sự kiện.
        String callerTrace = "feedfacefeedfacefeedfacefeedface";
        MDC.put(TraceIds.MDC_KEY, callerTrace);
        try {
            assertThat(processor.processBatch()).isGreaterThanOrEqualTo(1);
            assertThat(MDC.get(TraceIds.MDC_KEY)).isEqualTo(callerTrace);
        } finally {
            MDC.remove(TraceIds.MDC_KEY);
        }

        List<OutboxProbe.Call> calls = probe.callsOf(OutboxProbeHandler.NAME, eventId);
        assertThat(calls).hasSize(1);
        OutboxProbe.Call call = calls.get(0);
        assertThat(call.tenantInScope()).isEqualTo(tenant);
        assertThat(call.userInScope()).isEqualTo(TenantContext.SYSTEM_USER_ID);
        // Quyền handler khai báo; handler còn gọi JobProbeService (@PreAuthorize "tst.job:run") nên không bị từ chối.
        assertThat(call.authorities()).containsExactly("tst.job:run");
        assertThat(call.principalName()).isEqualTo("system:outbox:" + OutboxProbeHandler.NAME);
        assertThat(call.traceId()).isEqualTo(eventTrace);
        assertThat(call.inTransaction()).isTrue();
        assertThat(call.payload()).isEqualTo(new OutboxProbePayload(voucher, new BigDecimal("1500000.00")));

        EventRow row = rowOf(tenant, eventId);
        assertThat(row.status()).isEqualTo("DONE");
        assertThat(row.processedAt()).isEqualTo(T0);
        assertThat(row.attempts()).isZero();
        assertThat(handledOf(tenant, eventId)).containsExactly(OutboxProbeHandler.NAME);
        // Không rò ngữ cảnh worker sang luồng gọi.
        assertThat(TenantContext.currentTenantId()).isEmpty();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    /**
     * Tracer không được ghi đè MDC {@code traceId} của handler (ADR 0019): sau một {@code @PreAuthorize} trong handler (tracer
     * mở rồi đóng một observation) MDC vẫn phải là {@code trace_id} của sự kiện, cả khi {@code processBatch()} chạy trong một
     * observation đang mở như lúc Spring Boot chạy {@code OutboxPoller.poll} theo {@code @Scheduled}. Chỉ code của MEP được ghi
     * MDC {@code traceId}; tracer ghi sang khóa khác (xem {@code TracingMdcConfiguration}).
     */
    @Test
    void traceIdOfTheEventSurvivesAuthorizationChecksInsideTheHandler() {
        String bareTrace = "0123456789abcdef0123456789abcdef";
        UUID bareEvent = publish(UUID.randomUUID(), bareTrace, OutboxProbeHandler.EVENT_TYPE, payload());
        processor.processBatch();
        assertThat(probe.callsOf(OutboxProbeHandler.NAME, bareEvent))
                .singleElement()
                .satisfies(call -> assertThat(call.traceId()).isEqualTo(bareTrace));
        assertThat(probe.traceAfterAuthorization(bareEvent)).isEqualTo(bareTrace);

        String polledTrace = "fedcba9876543210fedcba9876543210";
        UUID polledEvent = publish(UUID.randomUUID(), polledTrace, OutboxProbeHandler.EVENT_TYPE, payload());
        Observation.createNotStarted("test.poll", observationRegistry).observe(processor::processBatch);
        assertThat(probe.callsOf(OutboxProbeHandler.NAME, polledEvent))
                .singleElement()
                .satisfies(call -> assertThat(call.traceId()).isEqualTo(polledTrace));
        assertThat(probe.traceAfterAuthorization(polledEvent)).isEqualTo(polledTrace);
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
    }

    @Test
    void failingHandlerIsRetriedWithBackoff() {
        UUID tenant = UUID.randomUUID();
        clock.setInstant(T0);
        probe.failNext(OutboxProbeHandler.NAME, 1);
        UUID eventId = publish(tenant, OutboxProbeHandler.EVENT_TYPE, payload());

        processor.processBatch();

        assertThat(probe.callsOf(OutboxProbeHandler.NAME, eventId)).hasSize(1);
        EventRow failed = rowOf(tenant, eventId);
        assertThat(failed.status()).isEqualTo("PENDING");
        assertThat(failed.attempts()).isEqualTo(1);
        assertThat(failed.availableAt()).isEqualTo(T0.plusSeconds(10));
        assertThat(failed.lastError())
                .startsWith("java.lang.IllegalStateException: ")
                .contains("outbox-probe lỗi có chủ ý");
        // Handler lỗi thì transaction của nó rollback, kể cả dòng ghi nhận.
        assertThat(handledOf(tenant, eventId)).isEmpty();

        clock.setInstant(T0.plusSeconds(5));
        processor.processBatch();
        assertThat(probe.callsOf(OutboxProbeHandler.NAME, eventId)).hasSize(1);
        assertThat(rowOf(tenant, eventId).attempts()).isEqualTo(1);

        clock.setInstant(T0.plusSeconds(10));
        processor.processBatch();
        assertThat(probe.callsOf(OutboxProbeHandler.NAME, eventId)).hasSize(2);
        EventRow done = rowOf(tenant, eventId);
        assertThat(done.status()).isEqualTo("DONE");
        assertThat(done.processedAt()).isEqualTo(T0.plusSeconds(10));
        assertThat(handledOf(tenant, eventId)).containsExactly(OutboxProbeHandler.NAME);
    }

    @Test
    void eventFailsAfterMaxAttempts() {
        UUID tenant = UUID.randomUUID();
        int maxAttempts = Objects.requireNonNull(environment.getProperty("mep.outbox.max-attempts", Integer.class));
        clock.setInstant(T0);
        probe.failNext(OutboxProbeHandler.NAME, 1000);
        UUID eventId = publish(tenant, OutboxProbeHandler.EVENT_TYPE, payload());

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            processor.processBatch();
            EventRow row = rowOf(tenant, eventId);
            assertThat(row.attempts()).isEqualTo(attempt);
            assertThat(row.status()).isEqualTo(attempt < maxAttempts ? "PENDING" : "FAILED");
            // Quá trần 1 giờ của giãn cách thì lần nào cũng đến hạn.
            clock.advance(Duration.ofHours(2));
        }

        assertThat(probe.callsOf(OutboxProbeHandler.NAME, eventId)).hasSize(maxAttempts);
        assertThat(rowOf(tenant, eventId).lastError()).contains("outbox-probe lỗi có chủ ý");
        // FAILED không còn được liệt kê và không được thử lại, dù hàng đợi quét tiếp.
        assertThat(store.claim(clock.instant(), 1000))
                .extracting(OutboxCandidate::eventId)
                .doesNotContain(eventId);
        processor.processBatch();
        assertThat(probe.callsOf(OutboxProbeHandler.NAME, eventId)).hasSize(maxAttempts);
        assertThat(rowOf(tenant, eventId).status()).isEqualTo("FAILED");
    }

    @Test
    void succeededHandlerIsNotRunAgainWhenAnotherHandlerFails() {
        UUID tenant = UUID.randomUUID();
        clock.setInstant(T0);
        probe.failNext(OutboxPairHandlerB.NAME, 1);
        UUID eventId = publish(tenant, OutboxPairHandlerA.EVENT_TYPE, payload());

        processor.processBatch();

        assertThat(probe.callsOf(OutboxPairHandlerA.NAME, eventId)).hasSize(1);
        assertThat(probe.callsOf(OutboxPairHandlerB.NAME, eventId)).hasSize(1);
        assertThat(rowOf(tenant, eventId).status()).isEqualTo("PENDING");
        assertThat(rowOf(tenant, eventId).attempts()).isEqualTo(1);
        // A đã commit cùng dòng ghi nhận; B rollback nên chưa có.
        assertThat(handledOf(tenant, eventId)).containsExactly(OutboxPairHandlerA.NAME);

        clock.advance(Duration.ofSeconds(10));
        processor.processBatch();

        assertThat(probe.callsOf(OutboxPairHandlerA.NAME, eventId)).hasSize(1);
        assertThat(probe.callsOf(OutboxPairHandlerB.NAME, eventId)).hasSize(2);
        assertThat(rowOf(tenant, eventId).status()).isEqualTo("DONE");
        assertThat(handledOf(tenant, eventId))
                .containsExactlyInAnyOrder(OutboxPairHandlerA.NAME, OutboxPairHandlerB.NAME);
    }

    @Test
    void concurrentProcessorsHandleEachEventOnce() {
        clock.setInstant(T0);
        List<UUID> tenants = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        List<Created> events = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            UUID tenant = tenants.get(i % tenants.size());
            events.add(new Created(tenant, publish(tenant, OutboxPairHandlerA.EVENT_TYPE, payload())));
        }

        List<Concurrency.Outcome<Integer>> outcomes =
                Concurrency.runTogether(2, Duration.ofSeconds(120), processor::processBatch);

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        for (Created event : events) {
            // Mỗi handler đúng một lần cho mỗi sự kiện, handler A luôn đứng trước handler B (theo tên).
            assertThat(probe.callsOf(event.eventId()))
                    .extracting(OutboxProbe.Call::handler)
                    .containsExactly(OutboxPairHandlerA.NAME, OutboxPairHandlerB.NAME);
            assertThat(rowOf(event.tenantId(), event.eventId()).status()).isEqualTo("DONE");
            assertThat(handledOf(event.tenantId(), event.eventId()))
                    .containsExactlyInAnyOrder(OutboxPairHandlerA.NAME, OutboxPairHandlerB.NAME);
        }
        // Tổng số lần gọi đúng bằng 2 handler × 30 sự kiện: không lần nào chạy thừa ở luồng thua.
        assertThat(events.stream()
                        .mapToInt(e -> probe.callsOf(e.eventId()).size())
                        .sum())
                .isEqualTo(60);
    }

    @Test
    void eventWithoutHandlersIsMarkedDone() {
        UUID tenant = UUID.randomUUID();
        clock.setInstant(T0);
        UUID eventId = publish(tenant, "tst.OutboxUnhandledHappened", payload());

        processor.processBatch();

        EventRow row = rowOf(tenant, eventId);
        assertThat(row.status()).isEqualTo("DONE");
        assertThat(row.processedAt()).isEqualTo(T0);
        assertThat(handledOf(tenant, eventId)).isEmpty();
        assertThat(probe.callsOf(eventId)).isEmpty();
    }

    @Test
    void unreadablePayloadCountsAsFailure() {
        UUID tenant = UUID.randomUUID();
        clock.setInstant(T0);
        UUID eventId = publish(
                tenant,
                OutboxProbeHandler.EVENT_TYPE,
                Map.of("voucherId", UUID.randomUUID(), "amount", "khong-phai-so"));

        processor.processBatch();

        // Handler không được gọi vì payload không đọc được; lần thất bại vẫn được đếm và dời hẹn.
        assertThat(probe.callsOf(eventId)).isEmpty();
        EventRow row = rowOf(tenant, eventId);
        assertThat(row.status()).isEqualTo("PENDING");
        assertThat(row.attempts()).isEqualTo(1);
        assertThat(row.availableAt()).isEqualTo(T0.plusSeconds(10));
        assertThat(row.lastError()).contains("tools.jackson");
        assertThat(handledOf(tenant, eventId)).isEmpty();
    }

    @Test
    void extraFieldsInPayloadAreIgnoredWhenReading() {
        UUID tenant = UUID.randomUUID();
        UUID voucher = UUID.randomUUID();
        clock.setInstant(T0);
        // Bản api mới ghi thêm field "note" mà bản worker này chưa biết: sự kiện vẫn đọc được (ADR 0017).
        UUID eventId = publish(
                tenant, OutboxProbeHandler.EVENT_TYPE, Map.of("voucherId", voucher, "amount", "10", "note", "mới"));

        processor.processBatch();

        assertThat(rowOf(tenant, eventId).status()).isEqualTo("DONE");
        assertThat(probe.callsOf(OutboxProbeHandler.NAME, eventId).get(0).payload())
                .isEqualTo(new OutboxProbePayload(voucher, new BigDecimal("10")));
    }

    @Test
    void purgeDeletesOnlyOldDoneEventsOfEveryTenant() {
        UUID tenant1 = UUID.randomUUID();
        UUID tenant2 = UUID.randomUUID();
        Instant cutoff = Instant.parse("1991-01-01T00:00:00Z");
        // retention mặc định 7 ngày: đặt đồng hồ sau mốc cắt đúng 7 ngày.
        clock.setInstant(cutoff.plus(Duration.ofDays(7)));
        Instant createdAt = Instant.parse("1990-01-01T00:00:00Z");
        Instant farFuture = Instant.parse("2099-01-01T00:00:00Z");

        UUID oldDone1 = insertEvent(tenant1, "DONE", createdAt, createdAt, cutoff.minusSeconds(1));
        UUID oldDone2 = insertEvent(tenant2, "DONE", createdAt, createdAt, Instant.parse("1990-07-01T00:00:00Z"));
        UUID boundaryDone = insertEvent(tenant1, "DONE", createdAt, createdAt, cutoff);
        UUID recentDone = insertEvent(tenant2, "DONE", createdAt, createdAt, cutoff.plus(Duration.ofDays(4)));
        UUID oldPending = insertEvent(tenant1, "PENDING", createdAt, farFuture, null);
        UUID oldFailed = insertEvent(tenant2, "FAILED", createdAt, createdAt, null);
        for (UUID eventId : List.of(oldDone1, boundaryDone, oldPending)) {
            insertHandled(tenant1, eventId, "ke-toan");
        }
        for (UUID eventId : List.of(oldDone2, recentDone, oldFailed)) {
            insertHandled(tenant2, eventId, "ke-toan");
        }

        purgeJob.run();

        // Chỉ sự kiện DONE có processed_at < mốc cắt (nghiêm ngặt) của cả hai tenant bị xóa, kèm dòng ghi nhận (cascade
        // do chủ bảng con chạy khi hàm SECURITY DEFINER xóa sự kiện).
        assertThat(existsEvent(tenant1, oldDone1)).isFalse();
        assertThat(existsEvent(tenant2, oldDone2)).isFalse();
        assertThat(handledOf(tenant1, oldDone1)).isEmpty();
        assertThat(handledOf(tenant2, oldDone2)).isEmpty();
        // Còn lại: đúng mốc cắt, mới hơn mốc, PENDING và FAILED (dù cũ) cùng dòng ghi nhận của chúng.
        for (UUID kept : List.of(boundaryDone, oldPending)) {
            assertThat(existsEvent(tenant1, kept)).as("tenant1 giữ %s", kept).isTrue();
            assertThat(handledOf(tenant1, kept)).containsExactly("ke-toan");
        }
        for (UUID kept : List.of(recentDone, oldFailed)) {
            assertThat(existsEvent(tenant2, kept)).as("tenant2 giữ %s", kept).isTrue();
            assertThat(handledOf(tenant2, kept)).containsExactly("ke-toan");
        }
        // Job để lại dấu vết ở plt.job_run.
        Long lastProcessed = jdbc.sql("""
                        select processed_count from plt.job_run
                        where job_name = 'outbox-purge' and status = 'SUCCEEDED'
                        order by id desc limit 1
                        """).query(Long.class).single();
        assertThat(lastProcessed).isGreaterThanOrEqualTo(2L);
    }

    @Test
    void purgeFunctionIsOwnedByTheCrossTenantRole() {
        Map<String, Object> definition = jdbc.sql("""
                        select pg_get_userbyid(p.proowner) as owner, p.prosecdef as definer
                        from pg_proc p where p.oid = 'plt.purge_outbox_events(timestamptz, integer)'::regprocedure
                        """).query().singleRow();

        assertThat(definition).containsEntry("owner", "mep_cross_tenant").containsEntry("definer", true);
    }

    @Test
    void metricsReflectPendingAndFailed() {
        UUID tenant = UUID.randomUUID();
        clock.setInstant(T0);
        Instant farFuture = Instant.parse("2099-01-01T00:00:00Z");
        // Mốc: mỗi lần quét làm mới gauge theo toàn hàng đợi (mọi tenant), nên đo độ lệch so với lần quét này.
        processor.processBatch();
        double pending0 = gauge("pending");
        double failed0 = gauge("failed");

        // Hai sự kiện PENDING chờ hẹn xa (không ai xử lý, như sự kiện đang chờ thử lại) và một sự kiện FAILED.
        insertEvent(tenant, "PENDING", T0.minusSeconds(100), farFuture, null);
        insertEvent(tenant, "PENDING", T0.minusSeconds(50), farFuture, null);
        insertEvent(tenant, "FAILED", T0.minusSeconds(10), T0, null);
        processor.processBatch();

        assertThat(gauge("pending")).isEqualTo(pending0 + 2);
        assertThat(gauge("failed")).isEqualTo(failed0 + 1);
        // Tuổi sự kiện PENDING cũ nhất tính từ created_at (kể cả sự kiện chờ hẹn): ít nhất là của sự kiện cũ nhất ở
        // đây.
        double age = meters.get("mep.outbox.pending.oldest.age").gauge().value();
        assertThat(age).isGreaterThanOrEqualTo(100.0);
        // Tuổi tính từ đồng hồ lúc scrape, không phải lúc quét: worker kẹt (không quét nữa) thì gauge vẫn tăng.
        clock.advance(Duration.ofSeconds(60));
        assertThat(meters.get("mep.outbox.pending.oldest.age").gauge().value()).isEqualTo(age + 60);
    }

    @Test
    void handlerRunsAndLagAreCounted() {
        UUID tenant = UUID.randomUUID();
        clock.setInstant(T0);
        double success0 = runs(OutboxProbeHandler.NAME, "success");
        double failure0 = runs(OutboxProbeHandler.NAME, "failure");
        Timer lag = meters.timer("mep.outbox.lag");
        long lagCount0 = lag.count();
        double lagTotal0 = lag.totalTime(TimeUnit.SECONDS);
        probe.failNext(OutboxProbeHandler.NAME, 1);
        publish(tenant, OutboxProbeHandler.EVENT_TYPE, payload());

        // Mọi test xóa sự kiện của mình ở @AfterEach và handler của loại này chỉ chạy với sự kiện của test này, nên số
        // lần
        // chạy và độ trễ tăng lên đúng bằng phần của một sự kiện này.
        processor.processBatch();
        assertThat(runs(OutboxProbeHandler.NAME, "failure")).isEqualTo(failure0 + 1);
        assertThat(runs(OutboxProbeHandler.NAME, "success")).isEqualTo(success0);
        // Chưa DONE nên chưa ghi độ trễ.
        assertThat(lag.count()).isEqualTo(lagCount0);
        assertThat(lag.totalTime(TimeUnit.SECONDS)).isEqualTo(lagTotal0);

        // Sự kiện xong sau 25 giây kể từ lúc ghi: độ trễ được ghi đúng một lần, tại lúc DONE.
        clock.setInstant(T0.plusSeconds(25));
        processor.processBatch();

        assertThat(runs(OutboxProbeHandler.NAME, "success")).isEqualTo(success0 + 1);
        assertThat(runs(OutboxProbeHandler.NAME, "failure")).isEqualTo(failure0 + 1);
        assertThat(lag.count()).isEqualTo(lagCount0 + 1);
        assertThat(lag.totalTime(TimeUnit.SECONDS) - lagTotal0).isEqualTo(25.0);
    }

    /**
     * Handler gọi một service {@code @Transactional} ném lỗi rồi nuốt lỗi đó: service tham gia transaction của worker nên
     * đánh dấu nó rollback-only, và dù thân handler trả về bình thường, transaction không commit được. Worker phải coi đó
     * là một lần thất bại (không {@code outbox_handled}, không dòng nào của handler hay của service còn lại), không được
     * coi cặp này là xong.
     */
    @Test
    void handlerSwallowingATransactionalServiceFailureIsStillAFailure() {
        UUID tenant = UUID.randomUUID();
        clock.setInstant(T0);
        double failure0 = runs(OutboxSwallowHandler.NAME, "failure");
        double success0 = runs(OutboxSwallowHandler.NAME, "success");
        UUID eventId = publish(tenant, OutboxSwallowHandler.EVENT_TYPE, payload());

        processor.processBatch();

        // Handler đã chạy tới cuối và trả về bình thường (nó nuốt lỗi), nhưng transaction không commit được.
        assertThat(probe.callsOf(OutboxSwallowHandler.NAME, eventId)).hasSize(1);
        EventRow row = rowOf(tenant, eventId);
        assertThat(row.status()).isEqualTo("PENDING");
        assertThat(row.attempts()).isEqualTo(1);
        assertThat(row.availableAt()).isEqualTo(T0.plusSeconds(10));
        assertThat(row.lastError()).startsWith("org.springframework.transaction.UnexpectedRollbackException");
        // Không ghi nhận xong và không dòng nào do handler hay service ghi còn lại.
        assertThat(handledOf(tenant, eventId)).isEmpty();
        assertThat(logMessagesOf(tenant)).isEmpty();
        assertThat(runs(OutboxSwallowHandler.NAME, "failure")).isEqualTo(failure0 + 1);
        assertThat(runs(OutboxSwallowHandler.NAME, "success")).isEqualTo(success0);
    }

    private double gauge(String status) {
        return meters.get("mep.outbox.events").tag("status", status).gauge().value();
    }

    private double runs(String handler, String result) {
        return meters.counter("mep.outbox.handler.runs", "handler", handler, "result", result)
                .count();
    }

    private static OutboxProbePayload payload() {
        return new OutboxProbePayload(UUID.randomUUID(), BigDecimal.TEN);
    }

    private UUID publish(UUID tenant, String eventType, Object payload) {
        return publish(tenant, null, eventType, payload);
    }

    /** Ghi sự kiện như module nghiệp vụ: {@code PlatformApi.publish} trong transaction của tenant (traceId lấy từ MDC). */
    private UUID publish(UUID tenant, @Nullable String traceId, String eventType, Object payload) {
        if (traceId != null) {
            MDC.put(TraceIds.MDC_KEY, traceId);
        }
        try {
            UUID eventId = TenantFixtures.asTenant(
                    tenant,
                    () -> tx.execute(
                            status -> platformApi.publish(eventType, AGGREGATE_TYPE, UUID.randomUUID(), payload)));
            created.add(new Created(tenant, Objects.requireNonNull(eventId)));
            return eventId;
        } finally {
            if (traceId != null) {
                MDC.remove(TraceIds.MDC_KEY);
            }
        }
    }

    private UUID insertEvent(
            UUID tenant, String status, Instant createdAt, Instant availableAt, @Nullable Instant processedAt) {
        UUID id = Ids.newId();
        inTenant(
                tenant,
                () -> jdbc.sql("""
                                insert into plt.outbox_event (id, tenant_id, event_type, aggregate_type, aggregate_id,
                                    payload, status, attempts, available_at, processed_at, version, created_at,
                                    created_by, updated_at, updated_by)
                                values (:id, :tenant, :eventType, :aggregateType, :aggregateId, cast('{}' as jsonb),
                                    :status, 0, :availableAt, cast(:processedAt as timestamptz), 0, :createdAt,
                                    :user, :createdAt, :user)
                                """)
                        .param("id", id)
                        .param("tenant", tenant)
                        .param("eventType", PURGE_TYPE)
                        .param("aggregateType", AGGREGATE_TYPE)
                        .param("aggregateId", UUID.randomUUID())
                        .param("status", status)
                        .param("availableAt", utc(availableAt))
                        .param("processedAt", processedAt == null ? null : utc(processedAt))
                        .param("createdAt", utc(createdAt))
                        .param("user", TenantContext.SYSTEM_USER_ID)
                        .update());
        created.add(new Created(tenant, id));
        return id;
    }

    private void insertHandled(UUID tenant, UUID eventId, String handler) {
        inTenant(
                tenant,
                () -> jdbc.sql("""
                                insert into plt.outbox_handled (id, tenant_id, event_id, handler, handled_at)
                                values (:id, :tenant, :eventId, :handler, :now)
                                """)
                        .param("id", Ids.newId())
                        .param("tenant", tenant)
                        .param("eventId", eventId)
                        .param("handler", handler)
                        .param("now", utc(clock.instant()))
                        .update());
    }

    private EventRow rowOf(UUID tenant, UUID eventId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("""
                                select status, attempts, available_at, last_error, processed_at
                                from plt.outbox_event where id = :id
                                """)
                        .param("id", eventId)
                        .query((rs, rowNum) -> new EventRow(
                                rs.getString("status"),
                                rs.getInt("attempts"),
                                rs.getObject("available_at", OffsetDateTime.class)
                                        .toInstant(),
                                rs.getString("last_error"),
                                Optional.ofNullable(rs.getObject("processed_at", OffsetDateTime.class))
                                        .map(OffsetDateTime::toInstant)
                                        .orElse(null)))
                        .single());
    }

    private boolean existsEvent(UUID tenant, UUID eventId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("select count(*) from plt.outbox_event where id = :id")
                                .param("id", eventId)
                                .query(Long.class)
                                .single()
                        > 0);
    }

    /** Các dòng {@code tst.sample_log} của tenant (do {@code OutboxSwallowHandler} và {@code RollbackProbeService} ghi). */
    private List<String> logMessagesOf(UUID tenant) {
        return inTenant(
                tenant,
                () -> jdbc.sql("select message from tst.sample_log where tenant_id = :tenant")
                        .param("tenant", tenant)
                        .query(String.class)
                        .list());
    }

    private List<String> handledOf(UUID tenant, UUID eventId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("select handler from plt.outbox_handled where event_id = :id order by handler")
                        .param("id", eventId)
                        .query(String.class)
                        .list());
    }

    private <T> T inTenant(UUID tenant, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(tenant, () -> tx.execute(status -> action.get())));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
