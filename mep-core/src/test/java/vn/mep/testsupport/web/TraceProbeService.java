package vn.mep.testsupport.web;

import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.testsupport.sample.SampleAudited;
import vn.mep.testsupport.sample.SampleAuditedRepository;

/**
 * Việc mẫu của {@link TraceProbeController}: trong một transaction (của {@code Idempotency-Key}) ghi một thực thể
 * {@code @AuditTrail} (một dòng {@code plt.audit_log}), một sự kiện {@code plt.outbox_event} và một dòng log, rồi báo lại
 * {@code traceId} mà MDC đang giữ ở từng chỗ. Test so các giá trị đó với nhau và với {@code traceId} của {@code ProblemDetail}.
 * Chỉ dùng trong test.
 */
@TestComponent
@Service
public class TraceProbeService {

    /** Loại sự kiện outbox mẫu; không có handler nào nhận nên worker coi là xong. */
    public static final String EVENT_TYPE = "tst.TraceProbeHappened";

    private static final Logger log = LoggerFactory.getLogger(TraceProbeService.class);

    private final SampleAuditedRepository repository;
    private final PlatformApi platform;
    private final TraceProbeGuard guard;

    public TraceProbeService(SampleAuditedRepository repository, PlatformApi platform, TraceProbeGuard guard) {
        this.repository = repository;
        this.platform = platform;
        this.guard = guard;
    }

    /** Ghi thực thể, sự kiện và một dòng log mang {@code marker}; trả id đã ghi và {@code traceId} trong MDC lúc đó. */
    @Transactional
    public Written write(String marker) {
        guard.check(); // @PreAuthorize chạy trước các lần ghi: tracer mở rồi đóng một observation
        SampleAudited entity = repository.saveAndFlush(new SampleAudited("trace-" + marker, BigDecimal.ONE));
        UUID entityId = entity.requireId();
        UUID eventId = platform.publish(EVENT_TYPE, "tst.sample_audited", entityId, new Payload(entityId));
        log.info("Trace probe đã ghi {}", marker);
        return new Written(entityId, eventId, MDC.get(TraceIds.MDC_KEY));
    }

    /** Ghi một dòng log rồi ném lỗi không lường trước: {@code ApiProblems} ghi {@code ERROR} và trả 500 {@code MEP-API-INTERNAL}. */
    public void fail(String marker) {
        log.info("Trace probe sắp lỗi {}", marker);
        throw new IllegalStateException("lỗi thử " + marker);
    }

    /** Nội dung sự kiện mẫu. */
    public record Payload(UUID entityId) {}

    /** Kết quả của {@link #write}: id thực thể, id sự kiện và {@code traceId} trong MDC lúc ghi (có thể {@code null}). */
    public record Written(
            UUID entityId, UUID eventId, @Nullable String mdcTraceId) {}
}
