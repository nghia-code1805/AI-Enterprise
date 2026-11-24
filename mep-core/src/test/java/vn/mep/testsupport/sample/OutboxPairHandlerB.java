package vn.mep.testsupport.sample;

import java.util.Set;
import org.springframework.boot.test.context.TestComponent;

/** Handler mẫu thứ hai của loại {@code tst.OutboxPairHappened}; xem {@link OutboxPairHandlerA}. */
@TestComponent
public class OutboxPairHandlerB extends RecordingOutboxHandler {

    public static final String NAME = "outbox-pair-b";
    public static final String EVENT_TYPE = OutboxPairHandlerA.EVENT_TYPE;

    OutboxPairHandlerB(OutboxProbe probe) {
        super(probe, NAME, EVENT_TYPE, Set.of());
    }
}
