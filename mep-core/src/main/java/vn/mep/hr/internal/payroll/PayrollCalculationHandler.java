package vn.mep.hr.internal.payroll;

import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;

/** Tính bảng lương ở core-worker khi có yêu cầu (ADR 0058). Chạy lại một yêu cầu đã xong thì không làm gì. */
@Component
@Profile("worker")
class PayrollCalculationHandler implements OutboxHandler<PayrollCalculationRequested> {

    private final PayrollRunner runner;

    PayrollCalculationHandler(PayrollRunner runner) {
        this.runner = runner;
    }

    @Override
    public String name() {
        return "hr-payroll-calculation";
    }

    @Override
    public String eventType() {
        return PayrollCalculationRequested.EVENT_TYPE;
    }

    @Override
    public Class<PayrollCalculationRequested> payloadType() {
        return PayrollCalculationRequested.class;
    }

    @Override
    public Set<String> permissions() {
        return Set.of("hr.payroll:update");
    }

    @Override
    public void handle(OutboxMessage message, PayrollCalculationRequested payload) {
        runner.run(payload.payrollId(), payload.requestNo());
    }
}
