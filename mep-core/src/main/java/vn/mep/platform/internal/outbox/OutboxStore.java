package vn.mep.platform.internal.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đọc ghi {@code plt.outbox_event} (ADR 0002, ADR 0017): ghi sự kiện cùng transaction với người gọi, liệt kê ứng viên
 * và số liệu cho worker. Module khác không dùng lớp này mà đi qua {@code PlatformApi.publish}.
 * <p>
 * <b>Ghi ({@link #append}):</b> {@link Propagation#MANDATORY} — không có transaction đang mở thì ném
 * {@code IllegalTransactionStateException} chứ không tự mở một transaction riêng: sự kiện tự commit riêng là sự kiện cho
 * một chứng từ có thể chưa tồn tại (hoặc đã rollback), phá bảo đảm của outbox. Insert bằng {@link JdbcClient} trong chính
 * transaction của người gọi, nên chịu RLS với tenant của transaction; cột {@code created_*}/{@code updated_*}/{@code version}
 * do ứng dụng đặt theo bean {@link Clock} và {@link TenantContext} (không có default ở database, như mọi bảng).
 * <p>
 * <b>Liệt kê ({@link #claim}, {@link #stats}):</b> gọi hàm {@code SECURITY DEFINER} của {@code mep_cross_tenant} nên chạy được
 * mà không có tenant và không cần transaction; hàm chỉ trả id, tenant, loại sự kiện và số đếm (ADR 0016). Thời điểm đi qua
 * tham số, lấy từ {@code Clock} của người gọi.
 */
@Component
public class OutboxStore {

    /** Dạng {@code event_type}: {@code <module>.<Tên>}, ví dụ {@code tst.SampleVoucherApproved}. */
    public static final Pattern EVENT_TYPE_PATTERN = Pattern.compile("^[a-z]{2,4}\\.[A-Z][A-Za-z0-9]{2,80}$");

    /** Dạng {@code aggregate_type}: {@code <module>.<bảng>}, ví dụ {@code tst.sample_voucher}. */
    public static final Pattern AGGREGATE_TYPE_PATTERN = Pattern.compile("^[a-z]{2,4}\\.[a-z][a-z0-9_]{1,60}$");

    /** Cỡ tối đa của payload sau khi tuần tự hóa thành JSON, tính bằng byte UTF-8. */
    public static final int MAX_PAYLOAD_BYTES = 65_536;

    /** Độ dài cột {@code trace_id}; traceId của lõi là 32 hex. */
    private static final int MAX_TRACE_ID_LENGTH = 32;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final PlatformJson json;

    public OutboxStore(JdbcClient jdbc, Clock clock, PlatformJson json) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.json = json;
    }

    /**
     * Ghi một sự kiện {@code PENDING} đến hạn ngay và trả id của nó. Xem {@code PlatformApi.publish} cho ý nghĩa các tham
     * số; ở đây là nơi kiểm dạng và cỡ.
     *
     * @throws IllegalArgumentException dạng {@code eventType}/{@code aggregateType} sai, hoặc payload quá
     *                                  {@value #MAX_PAYLOAD_BYTES} byte
     * @throws IllegalStateException    không có {@code TenantContext}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(String eventType, String aggregateType, UUID aggregateId, Object payload) {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(payload, "payload");
        if (!EVENT_TYPE_PATTERN.matcher(eventType).matches()) {
            throw new IllegalArgumentException(
                    "Loại sự kiện phải có dạng <module>.<Tên> khớp " + EVENT_TYPE_PATTERN.pattern() + ": " + eventType);
        }
        if (!AGGREGATE_TYPE_PATTERN.matcher(aggregateType).matches()) {
            throw new IllegalArgumentException("Loại đối tượng phát sinh sự kiện phải có dạng <module>.<bảng> khớp "
                    + AGGREGATE_TYPE_PATTERN.pattern() + ": " + aggregateType);
        }
        String payloadJson = json.write(payload);
        int payloadBytes = payloadJson.getBytes(StandardCharsets.UTF_8).length;
        if (payloadBytes > MAX_PAYLOAD_BYTES) {
            // Chỉ nêu cỡ và loại sự kiện, không in nội dung: payload là dữ liệu nghiệp vụ, không vào thông điệp lỗi hay
            // log.
            throw new IllegalArgumentException("Nội dung sự kiện " + eventType + " dài " + payloadBytes
                    + " byte, vượt giới hạn " + MAX_PAYLOAD_BYTES + " byte: chỉ đưa id và số liệu handler cần");
        }
        UUID tenantId = TenantContext.requireTenantId();
        UUID userId = TenantContext.currentUserId()
                .orElseThrow(() -> new IllegalStateException("Không xác định được người dùng của phiên hiện tại"));
        UUID eventId = Ids.newId();
        OffsetDateTime now = utc(clock.instant());
        jdbc.sql("""
                        insert into plt.outbox_event (id, tenant_id, event_type, aggregate_type, aggregate_id, payload,
                            status, attempts, available_at, trace_id, version, created_at, created_by, updated_at,
                            updated_by)
                        values (:id, :tenantId, :eventType, :aggregateType, :aggregateId, cast(:payload as jsonb),
                            'PENDING', 0, :now, :traceId, 0, :now, :userId, :now, :userId)
                        """)
                .param("id", eventId)
                .param("tenantId", tenantId)
                .param("eventType", eventType)
                .param("aggregateType", aggregateType)
                .param("aggregateId", aggregateId)
                .param("payload", payloadJson)
                .param("now", now)
                .param("traceId", currentTraceId())
                .param("userId", userId)
                .update();
        return eventId;
    }

    /**
     * Liệt kê tối đa {@code batchSize} sự kiện {@code PENDING} đã đến hạn tại {@code now} của <b>mọi tenant</b>, theo thứ tự
     * đến hạn. Chạy được khi không có {@code TenantContext}. Không khóa và không đổi trạng thái: việc giành sự kiện làm
     * sau, trong transaction của tenant (xem {@link OutboxCandidate}). {@code batchSize} được kẹp trong khoảng 1..1000 ở
     * hàm SQL.
     */
    public List<OutboxCandidate> claim(Instant now, int batchSize) {
        return jdbc.sql("select event_id, tenant_id, event_type from plt.claim_outbox_events(:now, :batchSize)")
                .param("now", utc(now))
                .param("batchSize", batchSize)
                .query((rs, rowNum) -> new OutboxCandidate(
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("event_type")))
                .list();
    }

    /** Số liệu hàng đợi của mọi tenant tại {@code now}; chạy được khi không có {@code TenantContext}. */
    public OutboxStats stats(Instant now) {
        return jdbc.sql("select pending, failed, oldest_pending_at from plt.outbox_stats(:now)")
                .param("now", utc(now))
                .query((rs, rowNum) -> {
                    OffsetDateTime oldest = rs.getObject("oldest_pending_at", OffsetDateTime.class);
                    return new OutboxStats(
                            rs.getLong("pending"), rs.getLong("failed"), oldest == null ? null : oldest.toInstant());
                })
                .single();
    }

    /**
     * Khóa sự kiện của worker: {@code PENDING} và đã đến hạn tại {@code now}, {@code for update skip locked}. Không có dòng
     * (đã {@code DONE}/{@code FAILED}, chưa đến hạn do một worker khác vừa dời hẹn, đang bị worker khác khóa, hoặc không
     * thuộc tenant của transaction) thì trả rỗng và người gọi bỏ qua sự kiện ở lượt này. Chạy trong transaction theo tenant
     * của sự kiện, dưới RLS; khóa nhả khi transaction kết thúc.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LockedEvent> lockDue(UUID eventId, Instant now) {
        return jdbc.sql("""
                        select id, tenant_id, event_type, aggregate_type, aggregate_id, created_at, trace_id,
                               cast(payload as text) as payload
                        from plt.outbox_event
                        where id = :id and status = 'PENDING' and available_at <= :now
                        for update skip locked
                        """)
                .param("id", eventId)
                .param("now", utc(now))
                .query((rs, rowNum) -> new LockedEvent(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("event_type"),
                        rs.getString("aggregate_type"),
                        rs.getObject("aggregate_id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getString("trace_id"),
                        rs.getString("payload")))
                .optional();
    }

    /** Handler này đã xử lý xong sự kiện này chưa ({@code plt.outbox_handled}); chạy sau khi đã khóa sự kiện. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isHandled(UUID eventId, String handler) {
        return jdbc.sql(
                        "select exists (select 1 from plt.outbox_handled where event_id = :eventId and handler = :handler)")
                .param("eventId", eventId)
                .param("handler", handler)
                .query(Boolean.class)
                .single();
    }

    /**
     * Ghi nhận handler đã xử lý xong sự kiện, cùng transaction với phần việc của handler. Trùng cặp (sự kiện, handler)
     * vi phạm {@code unique} và làm cả transaction (kể cả phần việc của handler) rollback.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markHandled(UUID tenantId, UUID eventId, String handler, Instant now) {
        jdbc.sql("""
                        insert into plt.outbox_handled (id, tenant_id, event_id, handler, handled_at)
                        values (:id, :tenantId, :eventId, :handler, :now)
                        """)
                .param("id", Ids.newId())
                .param("tenantId", tenantId)
                .param("eventId", eventId)
                .param("handler", handler)
                .param("now", utc(now))
                .update();
    }

    /**
     * Khóa sự kiện {@code PENDING} để ghi một lần thất bại và trả số lần đã thất bại trước đó; rỗng nếu sự kiện không còn
     * {@code PENDING} ({@code DONE}/{@code FAILED} không bao giờ được hồi sinh). Khác {@link #lockDue}: chờ khóa (tới
     * {@code lock_timeout} của phiên) thay vì bỏ qua, vì việc ghi thất bại không được mất; không kiểm {@code available_at}
     * vì sự kiện vừa được xử lý đã đến hạn.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OptionalInt lockPendingAttempts(UUID eventId) {
        return jdbc.sql("select attempts from plt.outbox_event where id = :id and status = 'PENDING' for update")
                .param("id", eventId)
                .query(Integer.class)
                .optional()
                .map(OptionalInt::of)
                .orElseGet(OptionalInt::empty);
    }

    /**
     * Ghi một lần thất bại: {@code attempts}, giờ thử lại, lỗi và (nếu hết số lần) trạng thái {@code FAILED}. Chỉ sửa khi
     * còn {@code PENDING}; gọi sau {@link #lockPendingAttempts} trong cùng transaction.
     *
     * @return {@code true} nếu đã sửa một dòng
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordFailure(
            UUID eventId, int attempts, boolean failed, Instant availableAt, String lastError, Instant now) {
        int updated = jdbc.sql("""
                        update plt.outbox_event
                        set attempts = :attempts, status = :status, available_at = :availableAt,
                            last_error = :lastError, version = version + 1, updated_at = :now, updated_by = :userId
                        where id = :id and status = 'PENDING'
                        """)
                .param("id", eventId)
                .param("attempts", attempts)
                .param("status", failed ? "FAILED" : "PENDING")
                .param("availableAt", utc(availableAt))
                .param("lastError", lastError)
                .param("now", utc(now))
                .param("userId", TenantContext.SYSTEM_USER_ID)
                .update();
        return updated > 0;
    }

    /**
     * Đặt sự kiện {@code DONE} nếu <b>mọi</b> handler trong {@code handlerNames} đã có dòng ở {@code plt.outbox_handled}.
     * Khóa sự kiện (chờ khóa, như {@link #lockPendingAttempts}) rồi mới đếm, nên không đua với handler đang chạy; chỉ sửa
     * khi còn {@code PENDING}. Không bao giờ đặt {@code DONE} khi còn handler chưa xong, kể cả khi người gọi tin là xong.
     *
     * @return {@code created_at} của sự kiện nếu đã đặt {@code DONE} (để đo độ trễ); rỗng nếu không còn {@code PENDING}
     *         hoặc còn handler chưa xong
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> markDoneIfComplete(UUID eventId, Collection<String> handlerNames, Instant now) {
        Optional<OffsetDateTime> createdAt = jdbc.sql(
                        "select created_at from plt.outbox_event where id = :id and status = 'PENDING' for update")
                .param("id", eventId)
                .query(OffsetDateTime.class)
                .optional();
        if (createdAt.isEmpty()) {
            return Optional.empty();
        }
        if (!handlerNames.isEmpty()) {
            long handled = jdbc.sql("""
                            select count(distinct handler) from plt.outbox_handled
                            where event_id = :eventId and handler in (:handlers)
                            """)
                    .param("eventId", eventId)
                    .param("handlers", handlerNames)
                    .query(Long.class)
                    .single();
            if (handled != handlerNames.size()) {
                return Optional.empty();
            }
        }
        int updated = jdbc.sql("""
                        update plt.outbox_event
                        set status = 'DONE', processed_at = :now, version = version + 1, updated_at = :now,
                            updated_by = :userId
                        where id = :id and status = 'PENDING'
                        """)
                .param("id", eventId)
                .param("now", utc(now))
                .param("userId", TenantContext.SYSTEM_USER_ID)
                .update();
        return updated > 0 ? Optional.of(createdAt.get().toInstant()) : Optional.empty();
    }

    /**
     * Xóa tối đa {@code batchSize} sự kiện {@code DONE} có {@code processed_at < before} của <b>mọi tenant</b> (job dọn của
     * worker), trả số đã xóa; nhỏ hơn {@code batchSize} nghĩa là đã hết. Dòng {@code plt.outbox_handled} xóa theo khóa ngoại.
     * Không bao giờ xóa {@code PENDING}/{@code FAILED}. Chạy được khi không có tenant (hàm {@code SECURITY DEFINER}, ADR
     * 0016); tự mở transaction nếu chưa có. {@code batchSize} kẹp trong 1..10000 ở hàm SQL.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public int purgeDone(Instant before, int batchSize) {
        return jdbc.sql("select plt.purge_outbox_events(cast(:before as timestamptz), :batch)")
                .param("before", utc(before))
                .param("batch", batchSize)
                .query(Integer.class)
                .single();
    }

    /**
     * Số sự kiện của tenant hiện tại đang {@code PENDING} hoặc {@code FAILED} thuộc một trong các loại đã cho mà handler tương ứng
     * chưa xử lý xong ({@code plt.outbox_handled}); dùng để khóa kỳ kế toán chờ bộ hạch toán (ADR 0033). Chạy dưới RLS trong
     * transaction của người gọi.
     *
     * @param handlerByEventType loại sự kiện → tên handler cần đã xử lý
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long unhandledCount(Map<String, String> handlerByEventType) {
        if (handlerByEventType.isEmpty()) {
            return 0;
        }
        List<Map.Entry<String, String>> entries = List.copyOf(handlerByEventType.entrySet());
        String[] types = entries.stream().map(Map.Entry::getKey).toArray(String[]::new);
        String[] handlers = entries.stream().map(Map.Entry::getValue).toArray(String[]::new);
        return jdbc.sql("""
                        select count(*)
                        from plt.outbox_event e
                        join unnest(cast(:types as text[]), cast(:handlers as text[])) as m(event_type, handler)
                          on m.event_type = e.event_type
                        where e.status in ('PENDING', 'FAILED')
                          and not exists (select 1 from plt.outbox_handled h
                                          where h.tenant_id = e.tenant_id and h.event_id = e.id and h.handler = m.handler)
                        """)
                .param("types", types)
                .param("handlers", handlers)
                .query(Long.class)
                .single();
    }

    /**
     * Sự kiện {@code FAILED} của mọi tenant, mới nhất trước, tối đa {@code limit} (kẹp 1..500 ở hàm SQL), cho bên vận hành (ADR
     * 0033). Không có nội dung hay lỗi gốc. Hàm {@code SECURITY DEFINER}, chạy được khi không có tenant.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public List<FailedEvent> listFailed(int limit) {
        return jdbc.sql("select * from plt.list_failed_outbox_events(:limit)")
                .param("limit", limit)
                .query((rs, rowNum) -> new FailedEvent(
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("event_type"),
                        rs.getInt("attempts"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /**
     * Đưa sự kiện {@code FAILED} về {@code PENDING} ({@code attempts = 0}, đến hạn ở {@code now}); {@code false} nếu không có sự
     * kiện đó hoặc nó không còn {@code FAILED}. Ngoại lệ có chủ ý của "{@code FAILED} không bao giờ được hồi sinh": chỉ bên vận
     * hành làm, bằng tay, sau khi đã sửa nguyên nhân (ADR 0033).
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public boolean retryFailed(UUID eventId, Instant now) {
        return jdbc.sql("select plt.retry_failed_outbox_event(:id, cast(:now as timestamptz), :actor)")
                .param("id", eventId)
                .param("now", utc(now))
                .param("actor", TenantContext.SYSTEM_USER_ID)
                .query(Boolean.class)
                .single();
    }

    /**
     * traceId của luồng hiện tại (MDC), hoặc {@code null} nếu không có hay không vừa cột (32 ký tự): không có thì
     * bỏ trống còn hơn làm hỏng việc ghi sự kiện chỉ vì một giá trị phụ trợ.
     */
    private static @Nullable String currentTraceId() {
        String traceId = MDC.get(TraceIds.MDC_KEY);
        if (traceId == null || traceId.isBlank() || traceId.length() > MAX_TRACE_ID_LENGTH) {
            return null;
        }
        return traceId;
    }

    /** Cột là {@code timestamptz} (micro giây): cắt về micro giây để so sánh {@code available_at <= now} khớp đồng hồ. */
    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }
}
