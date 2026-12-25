package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.hr.events.PayrollContributionsAccrued;

/**
 * Handler của bộ hạch toán cho HR-INS-REV: đảo bút toán trích và khấu trừ của bảng lương (ADR 0058). Bảng lương sang {@code POSTED} qua cổng của {@code hr} khi đủ hai bút toán.
 */
@Component
class PayrollContributionsReversedPostingHandler extends PostingEventHandler {

    PayrollContributionsReversedPostingHandler(PostingEngine engine) {
        super(PayrollContributionsAccrued.EVENT_TYPE_REVERSAL, PayrollContributionsAccrued.EVENT_CODE_REVERSAL, engine);
    }
}
