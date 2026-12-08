package vn.mep.platform.internal.document;

/** Hành động ghi vào lịch sử chứng từ ({@code plt.document_event.action}, ADR 0022). */
public enum DocumentAction {

    /** Sửa chứng từ hoặc dòng của nó khi còn nháp. */
    EDIT,

    /** Trình duyệt (Nháp sang Chờ duyệt, hoặc thẳng tới Đã duyệt khi luồng không đòi ai duyệt). */
    SUBMIT,

    /** Trả chứng từ chờ duyệt về nháp. */
    RETURN,

    /** Duyệt một cấp. */
    APPROVE
}
