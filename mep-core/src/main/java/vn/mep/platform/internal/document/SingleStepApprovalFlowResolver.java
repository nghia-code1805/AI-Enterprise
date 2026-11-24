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
        return ApprovalOutcome.APPROVED;
    }
}
