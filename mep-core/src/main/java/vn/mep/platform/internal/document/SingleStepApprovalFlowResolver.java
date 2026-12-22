package vn.mep.platform.internal.document;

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
        // Một cấp mặc định cộng các cấp thêm của chứng từ (ADR 0036): cấp đang chờ là currentLevel().
        return ref.currentLevel() > ref.extraLevels() ? ApprovalOutcome.APPROVED : ApprovalOutcome.PENDING;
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
