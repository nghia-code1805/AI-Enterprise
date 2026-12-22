package vn.mep.platform.kernel;

/**
 * Mã lỗi của khung chứng từ, nhóm {@code PLT}: mọi loại chứng từ ném qua {@link DocumentEntity} và
 * {@code DocumentLifecycle}, nên khác quy ước M4 (mã lỗi của module nằm ở {@code internal} của module), enum này đặt ở
 * {@code kernel} để module nào cũng bắt được mã mà không phụ thuộc {@code internal} (ADR 0017). Danh mục đầy đủ ở
 * {@code docs/api/ma-loi.md}; {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum DocumentErrorCode implements ErrorCode {

    /**
     * Trạng thái chứng từ không cho phép thao tác: sửa chứng từ không còn là nháp, chuyển trạng thái sai thứ tự, hoặc database
     * chặn (trigger {@code MEP01}, {@code MEP02}, {@code MEP04}).
     */
    DOCUMENT_INVALID_STATE("MEP-PLT-DOCUMENT-INVALID-STATE", 409, "Trạng thái chứng từ không cho phép thao tác này"),

    /** Người lập chứng từ không được tự duyệt chứng từ của mình (mục 10.3, tách nhiệm). */
    SELF_APPROVAL("MEP-PLT-SELF-APPROVAL", 403, "Người lập không được tự duyệt chứng từ"),

    /**
     * Người duyệt đã sửa, trình hoặc trả về chứng từ này, hoặc đã duyệt một cấp khác của nó (ADR 0022); cũng dùng khi gửi
     * kèm ngoại lệ tách nhiệm mà không đủ điều kiện (tính năng đang tắt, thiếu quyền, thiếu lý do).
     */
    SEPARATION_VIOLATION(
            "MEP-PLT-SEPARATION-VIOLATION", 403, "Người duyệt không được duyệt chứng từ này vì đã tham gia xử lý nó"),

    /** Người duyệt không giữ vai trò của cấp duyệt hiện tại theo luồng duyệt của doanh nghiệp (ADR 0022). */
    APPROVER_NOT_ELIGIBLE("MEP-PLT-APPROVER-NOT-ELIGIBLE", 403, "Người duyệt không giữ vai trò của cấp duyệt hiện tại"),

    /**
     * Chứng từ đòi một luồng duyệt đã cấu hình ({@link DocumentEntity#requiresConfiguredFlow()}) mà tenant chưa có luồng nào
     * khớp loại luồng ({@link DocumentEntity#approvalFlowType()}) và giá trị của nó (GĐ 2, D-9).
     */
    APPROVAL_FLOW_MISSING("MEP-PLT-APPROVAL-FLOW-MISSING", 422, "Chưa cấu hình luồng duyệt cho chứng từ này"),

    /** Chưa cấp được số chứng từ (chưa cấu hình bộ cấp số, hoặc loại chứng từ chưa có quy tắc đánh số). */
    NUMBERING_UNAVAILABLE("MEP-PLT-NUMBERING-UNAVAILABLE", 503, "Chưa cấp được số chứng từ");

    private final String code;
    private final int httpStatus;
    private final String title;

    DocumentErrorCode(String code, int httpStatus, String title) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.title = title;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }

    @Override
    public String title() {
        return title;
    }
}
