package vn.mep.platform.kernel;

/**
 * Mức tách nhiệm của một loại chứng từ khi duyệt (mục 10.3, ADR 0022): ai không được là người duyệt chứng từ. Là cờ khai
 * báo trên từng loại chứng từ ({@link DocumentEntity#separationLevel()}), không phải danh sách cứng. Người lập
 * ({@code createdBy}) không bao giờ được tự duyệt ở mọi mức.
 */
public enum SeparationLevel {

    /** Chỉ người lập không được duyệt. */
    CREATOR,

    /** Người lập, người đã trình hoặc trả về nháp chứng từ này, và người đã duyệt một cấp khác của nó. */
    WORKFLOW,

    /** Như {@link #WORKFLOW} và người đã sửa chứng từ hay dòng của nó. Mức mặc định. */
    FULL;

    /** Người từng trình hoặc trả về chứng từ có bị chặn duyệt không. */
    public boolean blocksWorkflowActors() {
        return this != CREATOR;
    }

    /** Người từng sửa chứng từ hoặc dòng của nó có bị chặn duyệt không. */
    public boolean blocksEditors() {
        return this == FULL;
    }
}
