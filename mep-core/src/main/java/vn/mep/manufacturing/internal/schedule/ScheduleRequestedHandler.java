package vn.mep.manufacturing.internal.schedule;

import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;

/** Xếp lịch ở core-worker khi có yêu cầu (ADR 0065). Chạy lại một lần đã xong thì không làm gì. */
@Component
@Profile("worker")
class ScheduleRequestedHandler implements OutboxHandler<ScheduleRequested> {

    private final ScheduleRunner runner;

    ScheduleRequestedHandler(ScheduleRunner runner) {
        this.runner = runner;
    }

    @Override
    public String name() {
        return "manufacturing-schedule";
    }

    @Override
    public String eventType() {
        return ScheduleRequested.EVENT_TYPE;
    }

    @Override
    public Class<ScheduleRequested> payloadType() {
        return ScheduleRequested.class;
    }

    @Override
    public Set<String> permissions() {
        return Set.of("manufacturing.plan:create");
    }

    @Override
    public void handle(OutboxMessage message, ScheduleRequested payload) {
        runner.run(payload.scheduleRunId());
    }
}
