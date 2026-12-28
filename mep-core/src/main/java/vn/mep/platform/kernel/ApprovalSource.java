package vn.mep.platform.kernel;

import java.util.List;

/**
 * Việc chờ duyệt không phải chứng từ, như khách hàng mới hay đề nghị tăng hạn mức (ADR 0073). Module làm chủ cài một bean;
 * {@code platform} gộp vào {@code GET /api/approvals/inbox}.
 */
public interface ApprovalSource {

    /**
     * Những việc {@code user} duyệt được ngay, cũ nhất trước, tối đa {@code limit} dòng. Phải dùng đúng điều kiện của lúc bấm duyệt:
     * đủ quyền, không phải người lập. Gọi trong transaction chỉ đọc của tenant.
     */
    List<ApprovalRequest> approvableBy(CurrentUser user, int limit);
}
