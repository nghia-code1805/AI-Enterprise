package vn.mep.testsupport.sample;

import java.util.Set;
import org.slf4j.MDC;
import org.springframework.boot.test.context.TestComponent;
import vn.mep.platform.OutboxMessage;
import vn.mep.platform.internal.web.TraceIds;

/**
 * Handler mẫu duy nhất của loại {@code tst.OutboxProbeHappened}: khai báo quyền {@code tst.job:run} và gọi
 * {@link JobProbeService#run()} (có {@code @PreAuthorize}) trong thân, nên mỗi lần chạy đều chứng minh danh tính hệ thống
 * của worker mang đúng quyền đã khai báo, rồi ghi lại MDC {@code traceId} sau lần kiểm quyền đó
 * ({@link OutboxProbe#traceAfterAuthorization}). Nạp bằng {@code MepWorkerIntegrationTest}.
 */
@TestComponent
public class OutboxProbeHandler extends RecordingOutboxHandler {

    public static final String NAME = "outbox-probe";
    public static final String EVENT_TYPE = "tst.OutboxProbeHappened";

    private final OutboxProbe probe;
    private final JobProbeService jobProbeService;

    OutboxProbeHandler(OutboxProbe probe, JobProbeService jobProbeService) {
        super(probe, NAME, EVENT_TYPE, Set.of("tst.job:run"));
        this.probe = probe;
        this.jobProbeService = jobProbeService;
    }

    @Override
    void doWork(OutboxMessage message) {
        jobProbeService.run();
        // Sau @PreAuthorize (tracer mở rồi đóng một observation): MDC traceId vẫn phải là của sự kiện.
        probe.recordTraceAfterAuthorization(message.eventId(), MDC.get(TraceIds.MDC_KEY));
    }
}
