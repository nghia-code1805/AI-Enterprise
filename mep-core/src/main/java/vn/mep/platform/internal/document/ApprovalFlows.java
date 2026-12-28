package vn.mep.platform.internal.document;

/** Các luồng duyệt đọc một lần, để xét nhiều chứng từ mà không truy vấn lại (ADR 0073). */
@FunctionalInterface
public interface ApprovalFlows {

    /** Cấp đang chờ của chứng từ. Không ném lỗi: thiếu luồng thì {@link ApprovalStep#flowMissing()}. */
    ApprovalStep step(DocumentRef ref);
}
