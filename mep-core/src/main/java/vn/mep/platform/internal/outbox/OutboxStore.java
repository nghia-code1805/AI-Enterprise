package vn.mep.platform.internal.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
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
