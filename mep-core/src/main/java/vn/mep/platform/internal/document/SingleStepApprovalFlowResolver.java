package vn.mep.platform.internal.document;

import java.util.Set;
import java.util.UUID;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;

/**
 * Luồng duyệt mặc định khi chưa có {@link ApprovalFlowResolver} nào được cấu hình: đúng một cấp duyệt. Gửi duyệt thì chờ
 * duyệt, một lần duyệt là đủ. Người lập tự duyệt vẫn bị chặn ở {@code DocumentLifecycle}.
 */
final class SingleStepApprovalFlowResolver implements ApprovalFlowResolver {

    @Override
    public ApprovalOutcome onSubmit(DocumentRef ref) {
        requireNoConfiguredFlowNeeded(ref);
        return ApprovalOutcome.PENDING;
    }

    @Override
    public ApprovalOutcome onApprove(DocumentRef ref, UUID approverId) {
        requireNoConfiguredFlowNeeded(ref);
        return ApprovalStep.withoutFlow(ref).isLast() ? ApprovalOutcome.APPROVED : ApprovalOutcome.PENDING;
    }

    @Override
    public ApprovalFlows load(Set<String> flowTypes) {
        return ApprovalStep::withoutFlow;
    }

    /** Không có bộ chọn luồng cấu hình được nên chứng từ đòi luồng đã cấu hình không đi tiếp được. */
    private static void requireNoConfiguredFlowNeeded(DocumentRef ref) {
        if (ref.requiresConfiguredFlow()) {
            throw new BusinessException(
                    DocumentErrorCode.APPROVAL_FLOW_MISSING,
                    "Chứng từ phải duyệt theo luồng \"" + ref.approvalFlowType()
                            + "\" nhưng hệ thống chưa có luồng duyệt nào được cấu hình.");
        }
    }
}
