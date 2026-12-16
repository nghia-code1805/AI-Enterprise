package vn.mep.platform.internal.document;

import java.util.UUID;

/**
 * Luồng duyệt mặc định khi chưa có {@link ApprovalFlowResolver} nào được cấu hình: đúng một cấp duyệt. Gửi duyệt thì chờ
 * duyệt, một lần duyệt là đủ. Người lập tự duyệt vẫn bị chặn ở {@code DocumentLifecycle}.
 */
final class SingleStepApprovalFlowResolver implements ApprovalFlowResolver {

    @Override
    public ApprovalOutcome onSubmit(DocumentRef ref) {
        return ApprovalOutcome.PENDING;
    }

    @Override
    public ApprovalOutcome onApprove(DocumentRef ref, UUID approverId) {
        // Một cấp mặc định cộng các cấp thêm của chứng từ (ADR 0036): cấp đang chờ là currentLevel().
        return ref.currentLevel() > ref.extraLevels() ? ApprovalOutcome.APPROVED : ApprovalOutcome.PENDING;
    }
}
