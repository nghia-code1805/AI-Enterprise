package vn.mep.platform.internal.document;

import java.util.UUID;

/**
 * Điểm mở rộng: luồng duyệt của chứng từ (mục 10.4). Bản thật theo {@code plt.approval_flow} (nhiều cấp, theo hạn mức
 * tiền, vai trò của cấp; ADR 0022); khi context không có bean nào thì {@code SingleStepApprovalFlowResolver} đòi đúng một lần duyệt.
 * <p>
 * Chỉ quyết định <b>còn cấp nào phải duyệt không</b>; việc chặn người lập tự duyệt do {@code DocumentLifecycle} làm trước khi
 * hỏi luồng. Lịch sử duyệt ({@code plt.document_event}) do {@code DocumentLifecycle} ghi, không phải cài đặt của điểm mở rộng này.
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
