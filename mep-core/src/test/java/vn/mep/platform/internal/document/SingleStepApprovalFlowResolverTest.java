package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.SeparationLevel;

/** Luồng một cấp mặc định cộng các cấp duyệt thêm của chứng từ ({@code extraApprovalLevels}, ADR 0036). */
class SingleStepApprovalFlowResolverTest {

    private final SingleStepApprovalFlowResolver resolver = new SingleStepApprovalFlowResolver();
    private final UUID approver = UUID.randomUUID();

    private static DocumentRef ref(int approvedLevels, int extraLevels) {
        return new DocumentRef(
                UUID.randomUUID(),
                "PAYMENT",
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                LocalDate.parse("2026-05-10"),
                SeparationLevel.FULL,
                null,
                approvedLevels,
                extraLevels,
                "PAYMENT",
                false);
    }

    @Test
    void withoutExtraLevelsOneApprovalIsEnough() {
        assertThat(resolver.onApprove(ref(0, 0), approver)).isEqualTo(ApprovalOutcome.APPROVED);
    }

    @Test
    void anExtraLevelNeedsASecondApprovalAndThenCompletes() {
        assertThat(resolver.onApprove(ref(0, 1), approver)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(ref(1, 1), approver)).isEqualTo(ApprovalOutcome.APPROVED);
    }

    @Test
    void submitAlwaysWaitsForAnApprover() {
        assertThat(resolver.onSubmit(ref(0, 1))).isEqualTo(ApprovalOutcome.PENDING);
    }

    @Test
    void aNegativeNumberOfExtraLevelsIsRejected() {
        assertThatThrownBy(() -> ref(0, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
