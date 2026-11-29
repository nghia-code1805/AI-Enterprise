package vn.mep.platform.internal.outbox;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.web.TraceIds;

/**
 * Xử lý một lô sự kiện outbox (ADR 0002, ADR 0017). Đảm bảo <b>mỗi sự kiện được mỗi handler xử lý đúng một lần</b> dù nhiều
 * worker (hay nhiều luồng) quét cùng lúc và dù handler khác của sự kiện lỗi.
 * <p>
 * Thuật toán của {@link #processBatch()}:
 * <ol>
 *   <li>{@code plt.claim_outbox_events} liệt kê (không khóa) tối đa {@code mep.outbox.batch-size} sự kiện đến hạn của mọi
 *       tenant;</li>
 *   <li>với mỗi ứng viên, lần lượt từng handler (sắp theo tên), mỗi cặp là <b>một transaction mới</b> mở trong
 *       {@link WorkerScope#callInTenant} (tenant của sự kiện, danh tính {@code outbox:<handler>} với đúng quyền handler khai
 *       báo): khóa sự kiện ({@code for update skip locked}, còn {@code PENDING} và đến hạn), bỏ qua nếu cặp đã có dòng
 *       {@code plt.outbox_handled}, nếu không thì giải mã payload, gọi handler và thêm dòng {@code outbox_handled} <b>cùng
 *       transaction</b>: handler lỗi thì phần việc của nó và dòng ghi nhận cùng rollback, handler thành công thì cùng
 *       commit. Không khóa được dòng (worker khác đang giữ, hoặc đã xong/đã dời hẹn) thì bỏ qua sự kiện ở lượt này;</li>
 *   <li>handler (hoặc việc giải mã payload) ném lỗi: một transaction theo tenant tăng {@code attempts}, dời
 *       {@code available_at} theo {@link OutboxBackoff}, ghi {@code last_error} và đặt {@code FAILED} khi hết
 *       {@code mep.outbox.max-attempts}; log {@code WARN} (lần cuối {@code ERROR}) và dừng các handler còn lại của sự kiện
 *       này ở lượt này. Handler đã xong trước đó đã commit nên không chạy lại ở lần thử sau;</li>
 *   <li>mọi handler đã xong (hoặc không có handler nào): một transaction theo tenant đặt {@code DONE} và
 *       {@code processed_at}, <b>chỉ khi</b> sự kiện còn {@code PENDING} và mọi handler đã có dòng {@code outbox_handled}.</li>
 * </ol>
 * Các bước ghi trạng thái sau handler luôn kiểm lại {@code status = 'PENDING'} dưới khóa dòng nên không bao giờ hồi sinh
 * một sự kiện đã {@code DONE}/{@code FAILED}. Việc ghi thất bại (bước 3) cũng bỏ qua khi cặp đã có dòng {@code outbox_handled}:
 * giữa lúc transaction của handler rollback (nhả khóa) và lúc ghi thất bại, một worker khác có thể đã chạy xong chính
 * handler đó.
 * <p>
 * Log và {@code @PreAuthorize} của handler chạy dưới MDC {@code traceId} của sự kiện (traceId của request đã phát sinh nó).
 * Thứ tự sự kiện của cùng một aggregate không được bảo đảm (ADR 0017). Gọi ngoài transaction: {@link WorkerScope} từ chối
 * mở phạm vi giữa một transaction.
 */
@Component
@Profile("worker")
public class OutboxProcessor {

    private static final Logger log = LoggerFactory.getLogger(OutboxProcessor.class);

    /** Danh tính cho các bước chỉ ghi trạng thái sự kiện (không chạy handler nào). */
    private static final String BOOKKEEPING_ACTOR = "outbox:processor";

    /** SQLState của hết thời gian chờ khóa dòng (lock_timeout). */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final OutboxStore store;
    private final OutboxHandlerRegistry registry;
    private final WorkerScope scope;
    private final TransactionTemplate tx;
    private final PlatformJson json;
    private final Clock clock;
    private final OutboxProperties properties;
    private final OutboxBackoff backoff;
    private final OutboxMetrics metrics;

    OutboxProcessor(
            OutboxStore store,
            OutboxHandlerRegistry registry,
            WorkerScope scope,
            TransactionTemplate tx,
            PlatformJson json,
            Clock clock,
            OutboxProperties properties,
            OutboxMetrics metrics) {
        this.store = store;
        this.registry = registry;
        this.scope = scope;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
        this.properties = properties;
        this.backoff = new OutboxBackoff(properties.backoffInitial(), properties.backoffMax());
        this.metrics = metrics;
    }

    /**
     * Quét và xử lý một lô sự kiện đến hạn của mọi tenant, rồi làm mới số liệu tồn đọng.
     *
     * @return số sự kiện đã được xử lý ở lượt này: sự kiện mà worker khóa được và chạy ít nhất một bước (xong, thử lại
     *         hay đặt {@code FAILED}); sự kiện bị bỏ qua vì worker khác đang giữ không tính
     */
    public int processBatch() {
        boolean scanFailed = false;
        List<OutboxCandidate> candidates;
        try {
            candidates = store.claim(clock.instant(), properties.batchSize());
        } catch (RuntimeException e) {
            scanFailed = true;
            // Không liệt kê được (database lỗi): bỏ qua lần quét này nhưng vẫn làm mới số liệu, để gauge không đứng
            // yên.
            log.error("Outbox: không liệt kê được sự kiện đến hạn, bỏ qua lần quét này", e);
            candidates = List.of();
        }
        int attempted = 0;
        for (OutboxCandidate candidate : candidates) {
            try {
                if (processEvent(candidate)) {
                    attempted++;
                }
            } catch (RuntimeException e) {
                // Lỗi hạ tầng (database, ghi trạng thái) của một sự kiện không được chặn các sự kiện còn lại trong lô:
                // sự kiện vẫn PENDING nên lần quét sau thử lại. Hết thời gian chờ khóa (worker khác đang giữ dòng) là
                // chuyện bình thường khi nhiều worker cùng quét, không phải lỗi.
                if (isLockTimeout(e)) {
                    log.warn(
                            "Outbox: hết thời gian chờ khóa khi xử lý sự kiện {} của tenant {}, lần quét sau thử lại",
                            candidate.eventId(),
                            candidate.tenantId());
                } else {
                    log.error(
                            "Outbox: không xử lý được sự kiện {} của tenant {}",
                            candidate.eventId(),
                            candidate.tenantId(),
                            e);
                }
            }
        }
        if (!refreshBacklog()) {
            scanFailed = true;
        }
        if (scanFailed) {
            // Một lần quét hỏng đếm đúng một lần, dù hỏng ở liệt kê, ở làm mới số liệu hay cả hai (database sập).
            metrics.recordScanError();
        }
        return attempted;
    }

    /** Xử lý một ứng viên; {@code true} nếu worker này khóa được sự kiện và làm ít nhất một bước. */
    private boolean processEvent(OutboxCandidate candidate) {
        List<OutboxHandler<?>> handlers = registry.handlersFor(candidate.eventType());
        Trace trace = new Trace();
        boolean touched = false;
        for (OutboxHandler<?> handler : handlers) {
            HandlerOutcome outcome;
            try {
                outcome = runHandler(candidate, handler, trace);
            } catch (Throwable failure) {
                metrics.recordHandlerRun(handler.name(), false);
                recordFailure(candidate, handler, trace, failure);
                if (failure instanceof VirtualMachineError fatal) {
                    throw fatal;
                }
                return true;
            }
            switch (outcome) {
                case SKIPPED -> {
                    return touched;
                }
                case ALREADY_HANDLED -> touched = true;
                case HANDLED -> {
                    touched = true;
                    metrics.recordHandlerRun(handler.name(), true);
                }
            }
        }
        boolean done = markDone(candidate, handlers, trace);
        return touched || done;
    }

    /** Một cặp (sự kiện, handler): một transaction mới theo tenant của sự kiện. */
    private <P> HandlerOutcome runHandler(OutboxCandidate candidate, OutboxHandler<P> handler, Trace trace) {
        // MDC đặt trước khi mở phạm vi: WorkerScope chỉ sinh traceId mới khi chưa có, nên mọi dòng log của sự kiện này
        // (handler
        // đầu tiên, ghi thất bại, DONE) cùng một traceId dù sự kiện không có trace_id.
        HandlerOutcome outcome = withTraceId(
                trace.traceId,
                () -> scope.callInTenant(
                        candidate.tenantId(),
                        "outbox:" + handler.name(),
                        handler.permissions(),
                        () -> tx.execute(status -> {
                            Optional<LockedEvent> locked = store.lockDue(candidate.eventId(), clock.instant());
                            if (locked.isEmpty()) {
                                return HandlerOutcome.SKIPPED;
                            }
                            LockedEvent event = locked.get();
                            // Sự kiện có trace_id (của request phát sinh nó) thì dùng nó cho mọi bước sau; không thì
                            // giữ
                            // traceId sinh riêng cho sự kiện này.
                            String eventTrace = event.traceId();
                            if (eventTrace != null) {
                                trace.traceId = eventTrace;
                            }
                            if (store.isHandled(event.eventId(), handler.name())) {
                                return HandlerOutcome.ALREADY_HANDLED;
                            }
                            return withTraceId(trace.traceId, () -> {
                                P payload = Objects.requireNonNull(
                                        json.read(event.payload(), handler.payloadType()), "Nội dung sự kiện rỗng");
                                handler.handle(messageOf(event), payload);
                                store.markHandled(event.tenantId(), event.eventId(), handler.name(), clock.instant());
                                return HandlerOutcome.HANDLED;
                            });
                        })));
        return Objects.requireNonNull(outcome);
    }

    private static OutboxMessage messageOf(LockedEvent event) {
        return new OutboxMessage(
                event.eventId(),
                event.tenantId(),
                event.eventType(),
                event.aggregateType(),
                event.aggregateId(),
                event.createdAt(),
                event.traceId());
    }

    /**
     * Ghi một lần thất bại của {@code handler} bằng một transaction mới theo tenant. Lỗi khi ghi (database mất kết nối)
     * được log rồi bỏ qua: sự kiện vẫn {@code PENDING} và lần quét sau thử lại, chỉ là lần thất bại này không được đếm.
     */
    private void recordFailure(OutboxCandidate candidate, OutboxHandler<?> handler, Trace trace, Throwable failure) {
        String error = JobRunner.describe(failure);
        try {
            Optional<FailureRecord> recorded = withTraceId(
                    trace.traceId,
                    () -> scope.callInTenant(
                            candidate.tenantId(),
                            "outbox:" + handler.name(),
                            Set.of(),
                            () -> tx.execute(status -> writeFailure(candidate, handler, error))));
            withTraceId(trace.traceId, () -> {
                logFailure(candidate, handler, failure, Objects.requireNonNull(recorded));
                return null;
            });
        } catch (RuntimeException e) {
            withTraceId(trace.traceId, () -> {
                logFailureNotRecorded(candidate, handler, failure, e);
                return null;
            });
        }
    }

    /**
     * Không ghi được lần thất bại: sự kiện vẫn {@code PENDING} và lần quét sau thử lại. Hết thời gian chờ khóa (55P03: worker
     * khác đang giữ dòng) chỉ là {@code WARN}, vì với nhiều worker cùng quét đó là chuyện thường; lỗi khác là {@code ERROR}.
     * Lỗi gốc của handler luôn được log kèm để không mất nguyên nhân.
     */
    private void logFailureNotRecorded(
            OutboxCandidate candidate, OutboxHandler<?> handler, Throwable failure, RuntimeException writeError) {
        if (isLockTimeout(writeError)) {
            log.warn(
                    "Outbox: handler {} lỗi ở sự kiện {} nhưng hết thời gian chờ khóa khi ghi lần thất bại; sự kiện vẫn chờ"
                            + " xử lý",
                    handler.name(),
                    candidate.eventId(),
                    failure);
        } else {
            log.error(
                    "Outbox: handler {} lỗi ở sự kiện {} nhưng không ghi được lần thất bại; sự kiện vẫn chờ xử lý",
                    handler.name(),
                    candidate.eventId(),
                    writeError);
            log.error("Lỗi gốc của handler {} ở sự kiện {}", handler.name(), candidate.eventId(), failure);
        }
    }

    /** Có {@link SQLException} {@code 55P03} (lock_not_available, do {@code lock_timeout}) trong chuỗi nguyên nhân không. */
    private static boolean isLockTimeout(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && visited.add(current); current = current.getCause()) {
            if (current instanceof SQLException sql && LOCK_NOT_AVAILABLE.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private Optional<FailureRecord> writeFailure(OutboxCandidate candidate, OutboxHandler<?> handler, String error) {
        Instant now = clock.instant();
        OptionalInt attempts = store.lockPendingAttempts(candidate.eventId());
        if (attempts.isEmpty()) {
            // Không còn PENDING (đã xong hoặc FAILED do worker khác): không hồi sinh, không đếm.
            return Optional.empty();
        }
        if (store.isHandled(candidate.eventId(), handler.name())) {
            // Worker khác đã chạy xong chính handler này sau khi transaction của ta rollback: không phải thất bại.
            return Optional.empty();
        }
        int next = attempts.getAsInt() + 1;
        boolean failed = next >= properties.maxAttempts();
        Duration delay = backoff.delayForAttempt(next);
        store.recordFailure(candidate.eventId(), next, failed, now.plus(delay), error, now);
        return Optional.of(new FailureRecord(next, failed, delay));
    }

    private void logFailure(
            OutboxCandidate candidate, OutboxHandler<?> handler, Throwable failure, Optional<FailureRecord> recorded) {
        if (recorded.isEmpty()) {
            log.warn(
                    "Outbox: handler {} lỗi ở sự kiện {} (tenant {}) nhưng sự kiện đã đổi trạng thái hoặc handler đã xong ở"
                            + " worker khác, không ghi lần thất bại",
                    handler.name(),
                    candidate.eventId(),
                    candidate.tenantId(),
                    failure);
            return;
        }
        FailureRecord record = recorded.get();
        if (record.failed()) {
            log.error(
                    "Outbox: handler {} lỗi ở sự kiện {} (tenant {}), đã thất bại {} lần: chuyển FAILED, chờ người xử lý",
                    handler.name(),
                    candidate.eventId(),
                    candidate.tenantId(),
                    record.attempts(),
                    failure);
        } else {
            log.warn(
                    "Outbox: handler {} lỗi ở sự kiện {} (tenant {}), lần thất bại {}/{}: thử lại sau {}",
                    handler.name(),
                    candidate.eventId(),
                    candidate.tenantId(),
                    record.attempts(),
                    properties.maxAttempts(),
                    record.delay(),
                    failure);
        }
    }

    /** Đặt {@code DONE} khi mọi handler đã xong; {@code true} nếu chính bước này đặt. */
    private boolean markDone(OutboxCandidate candidate, List<OutboxHandler<?>> handlers, Trace trace) {
        List<String> names = handlers.stream().map(OutboxHandler::name).toList();
        DoneRecord done = withTraceId(
                trace.traceId,
                () -> scope.callInTenant(
                        candidate.tenantId(),
                        BOOKKEEPING_ACTOR,
                        Set.of(),
                        () -> tx.execute(status -> {
                            Instant now = clock.instant();
                            return new DoneRecord(store.markDoneIfComplete(candidate.eventId(), names, now), now);
                        })));
        DoneRecord record = Objects.requireNonNull(done);
        record.createdAt().ifPresent(createdAt -> metrics.recordLag(createdAt, record.doneAt()));
        return record.createdAt().isPresent();
    }

    /**
     * Làm mới gauge tồn đọng; lỗi ở đây không được làm hỏng lần quét đã xử lý xong.
     *
     * @return {@code false} khi không làm mới được (gauge đang đứng yên ở giá trị cũ)
     */
    private boolean refreshBacklog() {
        try {
            metrics.updateBacklog(store.stats(clock.instant()));
            return true;
        } catch (RuntimeException e) {
            log.warn("Outbox: không làm mới số liệu tồn đọng", e);
            return false;
        }
    }

    /** Chạy {@code action} dưới MDC {@code traceId} đã cho, rồi trả MDC về như trước. */
    private static <T extends @Nullable Object> T withTraceId(String traceId, Supplier<T> action) {
        String previous = MDC.get(TraceIds.MDC_KEY);
        MDC.put(TraceIds.MDC_KEY, traceId);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                MDC.remove(TraceIds.MDC_KEY);
            } else {
                MDC.put(TraceIds.MDC_KEY, previous);
            }
        }
    }

    /** Kết quả của transaction một cặp (sự kiện, handler). */
    private enum HandlerOutcome {
        /** Không khóa được sự kiện (đang bị worker khác giữ, đã xong, hoặc chưa đến hạn): bỏ qua ở lượt này. */
        SKIPPED,
        /** Cặp này đã có dòng {@code outbox_handled}: không chạy lại. */
        ALREADY_HANDLED,
        /** Handler vừa chạy xong và đã commit cùng dòng {@code outbox_handled}. */
        HANDLED
    }

    /**
     * traceId dùng cho mọi dòng log của một sự kiện (handler, ghi thất bại, DONE). Khởi tạo bằng một traceId sinh riêng cho
     * sự kiện; nếu sự kiện có {@code trace_id} (của request đã phát sinh nó) thì thay bằng nó ngay khi khóa được dòng.
     */
    private static final class Trace {
        String traceId = TraceIds.newTraceId();
    }

    private record FailureRecord(int attempts, boolean failed, Duration delay) {}

    private record DoneRecord(Optional<Instant> createdAt, Instant doneAt) {}
}
