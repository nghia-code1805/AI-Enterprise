package vn.mep.platform.internal.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.approval.FlowCoverage.ActiveFlow;
import vn.mep.platform.internal.approval.FlowCoverage.Finding;
import vn.mep.platform.internal.approval.FlowCoverage.FlowProblem;
import vn.mep.platform.internal.approval.FlowCoverage.Roles;
import vn.mep.platform.internal.document.ApprovalFlowTypes.ApprovalFlowType;

/** Cảnh báo cấu hình luồng duyệt (thiết kế C1 lát 3, mục 4.3). */
class FlowCoverageTest {

    private static final ApprovalFlowType ORDER =
            new ApprovalFlowType("SALES_ORDER", "SALES_ORDER", "sales.order:approve", true, false);
    private static final ApprovalFlowType TIMESHEET =
            new ApprovalFlowType("TIMESHEET", "TIMESHEET", "hr.timesheet:approve", false, false);
    private static final ApprovalFlowType COUNT =
            new ApprovalFlowType("STOCK_COUNT", "STOCK_COUNT", "inventory.stock-count:approve", false, true);

    private final UUID head = UUID.randomUUID();
    private final UUID director = UUID.randomUUID();
    private final UUID cashier = UUID.randomUUID();

    private final Roles roles = new Roles(
            Map.of(
                    head, Set.of("sales.order:approve", "hr.timesheet:approve"),
                    director, Set.of("sales.order:approve"),
                    cashier, Set.of("finance.receipt:approve")),
            Set.of(head, cashier));

    @Test
    void aTypeWithoutAnyFlowIsFineUnlessItNeedsOne() {
        assertThat(FlowCoverage.check(ORDER, List.of(), roles)).isEmpty();
        assertThat(FlowCoverage.check(COUNT, List.of(), roles))
                .extracting(Finding::problem)
                .containsExactly(FlowProblem.FLOW_REQUIRED);
    }

    @Test
    void adjacentRangesLeaveNoGap() {
        List<ActiveFlow> flows = List.of(flow(0, null, "50000000", head), flow(0, "50000000", null, head));

        assertThat(FlowCoverage.check(ORDER, flows, roles)).isEmpty();
    }

    @Test
    void everyUncoveredRangeIsReportedOnceWithItsBounds() {
        List<ActiveFlow> flows =
                List.of(flow(0, "10", "50", head), flow(0, "100", "200", head), flow(0, "120", "150", head));

        assertThat(FlowCoverage.check(ORDER, flows, roles))
                .extracting(Finding::problem, f -> text(f.from()), f -> text(f.to()))
                .containsExactly(
                        tuple(FlowProblem.AMOUNT_GAP, "0", "10"),
                        tuple(FlowProblem.AMOUNT_GAP, "50", "100"),
                        tuple(FlowProblem.AMOUNT_GAP, "200", null));
    }

    @Test
    void aFlowHiddenBehindAHigherPriorityIsNeverUsedAndItsLevelsAreNotJudged() {
        ActiveFlow everything = flow(5, null, null, head);
        ActiveFlow hidden = flow(1, "100", null, cashier);

        assertThat(FlowCoverage.check(ORDER, List.of(hidden, everything), roles))
                .extracting(Finding::problem, Finding::flowId)
                .containsExactly(
                        tuple(FlowProblem.FLOW_NEVER_USED, hidden.flow().requireId()));
    }

    @Test
    void aLevelIsReportedWhenItsRoleCannotApproveOrNobodyHoldsIt() {
        ActiveFlow flow = flow(0, null, null, head, cashier, director);

        assertThat(FlowCoverage.check(ORDER, List.of(flow), roles))
                .extracting(Finding::problem, Finding::levelNo, Finding::roleId)
                .containsExactly(
                        tuple(FlowProblem.ROLE_CANNOT_APPROVE, 2, cashier),
                        tuple(FlowProblem.ROLE_WITHOUT_HOLDER, 3, director));
    }

    @Test
    void aTypeWithoutAmountOnlyMatchesAFlowWithoutBounds() {
        ActiveFlow bounded = flow(9, "0", null, head);

        assertThat(FlowCoverage.check(TIMESHEET, List.of(bounded), roles))
                .extracting(Finding::problem)
                .containsExactly(FlowProblem.AMOUNT_GAP, FlowProblem.FLOW_NEVER_USED);
        assertThat(FlowCoverage.check(TIMESHEET, List.of(flow(0, null, null, head)), roles))
                .isEmpty();
    }

    private static @Nullable String text(@Nullable BigDecimal amount) {
        return amount == null ? null : amount.toPlainString();
    }

    private static ActiveFlow flow(int priority, @Nullable String min, @Nullable String max, UUID... roleIds) {
        UUID id = UUID.randomUUID();
        ApprovalFlow flow = mock(ApprovalFlow.class);
        when(flow.requireId()).thenReturn(id);
        when(flow.getPriority()).thenReturn(priority);
        when(flow.getMinAmount()).thenReturn(min == null ? null : new BigDecimal(min));
        when(flow.getMaxAmount()).thenReturn(max == null ? null : new BigDecimal(max));
        return new ActiveFlow(flow, Arrays.asList(roleIds));
    }
}
