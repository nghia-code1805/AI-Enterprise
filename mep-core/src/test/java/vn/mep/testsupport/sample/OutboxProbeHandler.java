package vn.mep.testsupport.sample;

import java.util.Set;
import org.springframework.boot.test.context.TestComponent;
import vn.mep.platform.OutboxMessage;

/**
 * Handler mẫu duy nhất của loại {@code tst.OutboxProbeHappened}: khai báo quyền {@code tst.job:run} và gọi
 * {@link JobProbeService#run()} (có {@code @PreAuthorize}) trong thân, nên mỗi lần chạy đều chứng minh danh tính hệ thống
 * của worker mang đúng quyền đã khai báo. Nạp bằng {@code MepWorkerIntegrationTest}.
 */
@TestComponent
public class OutboxProbeHandler extends RecordingOutboxHandler {

    public static final String NAME = "outbox-probe";
    public static final String EVENT_TYPE = "tst.OutboxProbeHappened";

    private final JobProbeService jobProbeService;

    OutboxProbeHandler(OutboxProbe probe, JobProbeService jobProbeService) {
        super(probe, NAME, EVENT_TYPE, Set.of("tst.job:run"));
        this.jobProbeService = jobProbeService;
    }

    @Override
    void doWork(OutboxMessage message) {
        jobProbeService.run();
    }
}
