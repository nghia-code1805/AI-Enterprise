package vn.mep.platform.internal.document;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.DataScope;

/**
 * Một người có duyệt được một chứng từ đang chờ không (ADR 0073). Dùng cho hàng chờ và nút duyệt; ghép từ đúng những phép xét mà
 * {@link DefaultDocumentLifecycle} dùng lúc bấm duyệt: {@link SeparationRules}, {@link ApprovalFlows}, {@link ApproverRoles}.
 *
 * @param blocker   lý do đầu tiên không duyệt được; null là duyệt được
 * @param conflicts việc người này đã làm trên chứng từ, xét theo mức tách nhiệm
 * @param step      cấp đang chờ
 */
record ApprovalVerdict(@Nullable ApprovalBlocker blocker, Set<DocumentAction> conflicts, ApprovalStep step) {

    /**
     * @param base    chứng từ, chưa kèm số cấp đã duyệt
     * @param history lịch sử của chính chứng từ đó, theo thứ tự ghi
     * @param scope   nơi quyền duyệt loại này của {@code user} có hiệu lực; null là không giữ quyền
     */
    static ApprovalVerdict of(
            DocumentRef base,
            List<DocumentEvent> history,
            UUID user,
            @Nullable DataScope scope,
            ApproverRoles.Held roles,
            ApprovalFlows flows) {
        DocumentRef ref = base.withApprovedLevels(SeparationRules.approvedLevels(history));
        Set<DocumentAction> conflicts = SeparationRules.conflicts(ref.separationLevel(), user, history);
        ApprovalStep step = flows.step(ref);
        return new ApprovalVerdict(blocker(ref, user, scope, roles, conflicts, step), conflicts, step);
    }

    private static @Nullable ApprovalBlocker blocker(
            DocumentRef ref,
            UUID user,
            @Nullable DataScope scope,
            ApproverRoles.Held roles,
            Set<DocumentAction> conflicts,
            ApprovalStep step) {
        if (scope == null) {
            return ApprovalBlocker.PERMISSION;
        }
        if (!scope.contains(ref.orgUnitId())) {
            return ApprovalBlocker.SCOPE;
        }
        if (SeparationRules.isCreator(ref, user)) {
            return ApprovalBlocker.SELF;
        }
        ApprovalBlocker separation = separation(conflicts);
        return separation != null ? separation : flowBlocker(ref, roles, step);
    }

    private static @Nullable ApprovalBlocker separation(Set<DocumentAction> conflicts) {
        if (conflicts.contains(DocumentAction.APPROVE)) {
            return ApprovalBlocker.OTHER_LEVEL;
        }
        if (conflicts.contains(DocumentAction.EDIT)) {
            return ApprovalBlocker.EDITED;
        }
        if (conflicts.contains(DocumentAction.SUBMIT)) {
            return ApprovalBlocker.SUBMITTED;
        }
        return conflicts.contains(DocumentAction.RETURN) ? ApprovalBlocker.RETURNED : null;
    }

    private static @Nullable ApprovalBlocker flowBlocker(DocumentRef ref, ApproverRoles.Held roles, ApprovalStep step) {
        if (step.flowMissing()) {
            return ApprovalBlocker.FLOW_MISSING;
        }
        ApprovalStep.LevelRole role = step.role();
        return role == null || roles.holds(role.roleId(), ref.orgUnitId()) ? null : ApprovalBlocker.ROLE;
    }

    boolean approvable() {
        return blocker == null;
    }

    /**
     * Chỉ vướng việc "đã sửa, trình hoặc trả về", là thứ ngoại lệ của Giám đốc bỏ qua được (ADR 0022), và mọi điều kiện khác đều đạt.
     */
    boolean onlyWaivableConflict(DocumentRef ref, ApproverRoles.Held roles) {
        return (blocker == ApprovalBlocker.EDITED
                        || blocker == ApprovalBlocker.SUBMITTED
                        || blocker == ApprovalBlocker.RETURNED)
                && flowBlocker(ref, roles, step) == null;
    }
}
