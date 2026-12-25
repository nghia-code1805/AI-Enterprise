package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.hr.events.PayrollContributionsAccrued;

/**
 * Handler của bộ hạch toán cho HR-INS: trích và khấu trừ bảo hiểm, kinh phí công đoàn, thuế TNCN. Nợ chi phí và 334 / Có 338, 3335 (ADR 0058). Bảng lương sang {@code POSTED} qua cổng của {@code hr} khi đủ hai bút toán.
 */
@Component
class PayrollContributionsAccruedPostingHandler extends PostingEventHandler {

    PayrollContributionsAccruedPostingHandler(PostingEngine engine) {
        super(PayrollContributionsAccrued.EVENT_TYPE, PayrollContributionsAccrued.EVENT_CODE, engine);
    }
}
