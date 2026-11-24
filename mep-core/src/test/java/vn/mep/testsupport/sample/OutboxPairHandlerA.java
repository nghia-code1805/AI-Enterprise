package vn.mep.testsupport.sample;

import java.util.Set;
import org.springframework.boot.test.context.TestComponent;

/**
 * Handler mẫu thứ nhất của loại {@code tst.OutboxPairHappened} (cặp với {@link OutboxPairHandlerB}): kiểm một sự kiện có
 * hai handler, handler này đứng trước theo thứ tự tên. Nạp bằng {@code MepWorkerIntegrationTest}.
 */
@TestComponent
public class OutboxPairHandlerA extends RecordingOutboxHandler {

    public static final String NAME = "outbox-pair-a";
    public static final String EVENT_TYPE = "tst.OutboxPairHappened";

    OutboxPairHandlerA(OutboxProbe probe) {
        super(probe, NAME, EVENT_TYPE, Set.of());
    }
}
