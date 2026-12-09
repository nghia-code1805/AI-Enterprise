package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.SeparationLevel;

/** Quy tắc tách nhiệm của người duyệt (mục 10.3, ADR 0022) trên lịch sử dựng tay, không cần Spring hay database. */
class SeparationRulesTest {

    private static final UUID CREATOR = UUID.randomUUID();
    private static final UUID ALICE = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2026-03-15T01:00:00Z");

    @Test
    void emptyHistoryHasNoConflictAtAnyLevel() {
        for (SeparationLevel level : SeparationLevel.values()) {
            assertThat(SeparationRules.conflicts(level, ALICE, List.of())).isEmpty();
        }
    }

    @Test
    void creatorLevelIgnoresEverythingInTheHistory() {
        List<DocumentEvent> history = List.of(
                event(DocumentAction.EDIT, null, ALICE),
                event(DocumentAction.SUBMIT, null, ALICE),
                event(DocumentAction.RETURN, null, ALICE));

        assertThat(SeparationRules.conflicts(SeparationLevel.CREATOR, ALICE, history))
                .isEmpty();
    }

    @Test
    void workflowLevelBlocksSubmitterAndReturnerButNotEditor() {
        List<DocumentEvent> history = List.of(
                event(DocumentAction.EDIT, null, BOB),
                event(DocumentAction.SUBMIT, null, ALICE),
                event(DocumentAction.RETURN, null, CREATOR),
                event(DocumentAction.SUBMIT, null, ALICE));

        assertThat(SeparationRules.conflicts(SeparationLevel.WORKFLOW, ALICE, history))
                .containsExactly(DocumentAction.SUBMIT);
        assertThat(SeparationRules.conflicts(SeparationLevel.WORKFLOW, CREATOR, history))
                .containsExactly(DocumentAction.RETURN);
        assertThat(SeparationRules.conflicts(SeparationLevel.WORKFLOW, BOB, history))
                .isEmpty();
    }

    @Test
    void fullLevelAlsoBlocksEditors() {
        List<DocumentEvent> history =
                List.of(event(DocumentAction.EDIT, null, BOB), event(DocumentAction.SUBMIT, null, ALICE));

        assertThat(SeparationRules.conflicts(SeparationLevel.FULL, BOB, history))
                .containsExactly(DocumentAction.EDIT);
    }

    @Test
    void conflictsListEveryKindOfActionOfTheSamePerson() {
        List<DocumentEvent> history = List.of(
                event(DocumentAction.EDIT, null, ALICE),
                event(DocumentAction.SUBMIT, null, ALICE),
                event(DocumentAction.RETURN, null, ALICE));

        assertThat(SeparationRules.conflicts(SeparationLevel.FULL, ALICE, history))
                .containsExactlyInAnyOrder(DocumentAction.EDIT, DocumentAction.SUBMIT, DocumentAction.RETURN);
    }

    @Test
    void approvingAnotherLevelOfTheCurrentCycleConflicts() {
        List<DocumentEvent> history =
                List.of(event(DocumentAction.SUBMIT, null, CREATOR), event(DocumentAction.APPROVE, 1, ALICE));

        assertThat(SeparationRules.conflicts(SeparationLevel.WORKFLOW, ALICE, history))
                .containsExactly(DocumentAction.APPROVE);
        assertThat(SeparationRules.conflicts(SeparationLevel.CREATOR, ALICE, history))
                .isEmpty();
    }

    @Test
    void anApprovalBeforeTheLatestSubmitDoesNotConflict() {
        // Duyệt cấp 1, bị trả về, trình lại: lượt mới duyệt lại từ đầu nên lần duyệt cũ không còn tính.
        List<DocumentEvent> history = List.of(
                event(DocumentAction.SUBMIT, null, CREATOR),
                event(DocumentAction.APPROVE, 1, ALICE),
                event(DocumentAction.RETURN, null, BOB),
                event(DocumentAction.SUBMIT, null, CREATOR));

        assertThat(SeparationRules.conflicts(SeparationLevel.FULL, ALICE, history))
                .isEmpty();
        // Nhưng người đã trả về thì vẫn bị chặn: RETURN tính trên toàn bộ lịch sử.
        assertThat(SeparationRules.conflicts(SeparationLevel.FULL, BOB, history))
                .containsExactly(DocumentAction.RETURN);
    }

    @Test
    void approvedLevelsCountsOnlyTheCurrentCycle() {
        assertThat(SeparationRules.approvedLevels(List.of())).isZero();
        assertThat(SeparationRules.approvedLevels(List.of(event(DocumentAction.SUBMIT, null, CREATOR))))
                .isZero();
        assertThat(SeparationRules.approvedLevels(List.of(
                        event(DocumentAction.SUBMIT, null, CREATOR),
                        event(DocumentAction.APPROVE, 1, ALICE),
                        event(DocumentAction.APPROVE, 2, BOB))))
                .isEqualTo(2);
        assertThat(SeparationRules.approvedLevels(List.of(
                        event(DocumentAction.SUBMIT, null, CREATOR),
                        event(DocumentAction.APPROVE, 1, ALICE),
                        event(DocumentAction.RETURN, null, BOB),
                        event(DocumentAction.SUBMIT, null, CREATOR))))
                .isZero();
    }

    private static DocumentEvent event(DocumentAction action, Integer level, UUID actor) {
        return new DocumentEvent(action, level, actor, T0, null, false);
    }
}
