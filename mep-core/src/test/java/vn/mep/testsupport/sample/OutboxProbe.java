package vn.mep.testsupport.sample;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;

/**
 * Sổ ghi và công tắc cho các handler outbox mẫu ({@link OutboxProbeHandler}, {@link OutboxPairHandlerA},
 * {@link OutboxPairHandlerB}; ADR 0017): mỗi lần handler được gọi thì ghi lại hoàn cảnh chạy ({@link Call}), và test đặt
 * trước cho một handler "lỗi N lần kế tiếp" ({@link #failNext}).
 * <p>
 * Là bean dùng chung của context worker (nạp bằng {@code MepWorkerIntegrationTest}), nên trạng thái phải được đặt lại ở
 * đầu mỗi test ({@link #reset()}), và test chỉ khẳng định về sự kiện của chính nó (lọc theo {@code eventId}).
 */
@TestComponent
public class OutboxProbe {

    /**
     * Hoàn cảnh của một lần gọi {@code handle}, chụp ngay trong thân handler.
     *
     * @param handler        tên handler
     * @param eventId        sự kiện được xử lý
     * @param tenantInScope  {@code TenantContext.currentTenantId()} lúc handler chạy
     * @param userInScope    {@code TenantContext.currentUserId()} lúc handler chạy
     * @param authorities    quyền trong {@code SecurityContext} lúc handler chạy
     * @param principalName  tên của danh tính ({@code Authentication.getName()})
     * @param traceId        MDC {@code traceId} lúc handler chạy
     * @param inTransaction  có transaction thật đang mở hay không
     * @param payload        nội dung đã giải mã
     */
    public record Call(
            String handler,
            UUID eventId,
            @Nullable UUID tenantInScope,
            @Nullable UUID userInScope,
            Set<String> authorities,
            @Nullable String principalName,
            @Nullable String traceId,
            boolean inTransaction,
            Object payload) {}

    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final Map<String, AtomicInteger> failuresLeft = new ConcurrentHashMap<>();
    private final Map<UUID, String> traceAfterAuthorization = new ConcurrentHashMap<>();

    /** Xóa sổ ghi và mọi công tắc lỗi; gọi ở đầu mỗi test. */
    public void reset() {
        calls.clear();
        failuresLeft.clear();
        traceAfterAuthorization.clear();
    }

    /** {@code handler} ném lỗi ở {@code times} lần gọi kế tiếp (sau đó chạy bình thường). */
    public void failNext(String handler, int times) {
        failuresLeft.put(handler, new AtomicInteger(times));
    }

    /** Mọi lần gọi {@code handler} cho {@code eventId}, theo thứ tự ghi. */
    public List<Call> callsOf(String handler, UUID eventId) {
        return calls.stream()
                .filter(call -> call.handler().equals(handler) && call.eventId().equals(eventId))
                .toList();
    }

    /** Mọi lần gọi cho {@code eventId} (mọi handler), theo thứ tự ghi. */
    public List<Call> callsOf(UUID eventId) {
        return calls.stream().filter(call -> call.eventId().equals(eventId)).toList();
    }

    /** Ghi MDC {@code traceId} thấy được SAU khi handler đã đi qua một {@code @PreAuthorize} (nơi tracer mở và đóng một observation). */
    void recordTraceAfterAuthorization(UUID eventId, @Nullable String traceId) {
        traceAfterAuthorization.put(eventId, traceId == null ? "" : traceId);
    }

    /** MDC {@code traceId} sau {@code @PreAuthorize} của handler {@link OutboxProbeHandler} cho {@code eventId}; {@code null} nếu chưa ghi, chuỗi rỗng nếu MDC trống. */
    public @Nullable String traceAfterAuthorization(UUID eventId) {
        return traceAfterAuthorization.get(eventId);
    }

    void record(Call call) {
        calls.add(call);
    }

    /** Có nên làm {@code handler} lỗi ở lần gọi này không (và trừ một lần khỏi công tắc). */
    boolean consumeFailure(String handler) {
        AtomicInteger left = failuresLeft.get(handler);
        return left != null && left.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
    }
}
