package vn.mep.manufacturing.internal.mrp;

import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;

/** Chạy MRP ở core-worker khi có yêu cầu (ADR 0053). Chạy lại một lần đã xong thì không làm gì. */
@Component
@Profile("worker")
class MrpRequestedHandler implements OutboxHandler<MrpRequested> {

    private final MrpRunner runner;

    MrpRequestedHandler(MrpRunner runner) {
        this.runner = runner;
    }

    @Override
    public String name() {
        return "manufacturing-mrp";
    }

    @Override
    public String eventType() {
        return MrpRequested.EVENT_TYPE;
    }

    @Override
    public Class<MrpRequested> payloadType() {
        return MrpRequested.class;
    }

    @Override
    public Set<String> permissions() {
        return Set.of("manufacturing.plan:create");
    }

    @Override
    public void handle(OutboxMessage message, MrpRequested payload) {
        runner.run(payload.mrpRunId());
    }
}
