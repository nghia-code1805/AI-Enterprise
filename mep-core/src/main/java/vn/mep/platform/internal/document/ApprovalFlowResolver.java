package vn.mep.platform.internal.document;

import java.util.UUID;

/**
 * Điểm mở rộng: luồng duyệt của chứng từ (mục 10.4). GĐ 0 cài đặt thật theo {@code plt.approval_flow} (nhiều cấp, theo
 * hạn mức tiền, theo đơn vị); cho tới lúc đó {@code SingleStepApprovalFlowResolver} đòi đúng một lần duyệt.
 * <p>
 * Chỉ quyết định <b>còn cấp nào phải duyệt không</b>; việc chặn người lập tự duyệt do {@code DocumentLifecycle} làm trước khi
 * hỏi luồng. Cài đặt có thể ghi bước duyệt ({@code plt.approval_step}) trong cùng transaction.
 */
public interface ApprovalFlowResolver {

    /**
     * Chứng từ vừa được gửi duyệt: {@link ApprovalOutcome#PENDING} nếu cần người duyệt, {@link ApprovalOutcome#APPROVED} nếu
     * luồng không đòi ai duyệt (chứng từ đi thẳng tới Đã duyệt).
     */
    ApprovalOutcome onSubmit(DocumentRef ref);

    /**
     * Người duyệt {@code approverId} vừa duyệt một cấp: {@link ApprovalOutcome#PENDING} nếu còn cấp sau,
     * {@link ApprovalOutcome#APPROVED} nếu đó là cấp cuối.
     */
    ApprovalOutcome onApprove(DocumentRef ref, UUID approverId);
}
