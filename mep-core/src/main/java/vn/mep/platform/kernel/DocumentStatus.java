package vn.mep.platform.kernel;

/**
 * Trạng thái của một chứng từ (mục 12.2, ADR 0017): Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ. Giá trị là chuỗi lưu ở cột
 * {@code status} (có {@code check} và hàm trigger dùng chung của {@code plt} cùng đọc cột này).
 * <p>
 * Chuyển hợp lệ (5 cặp, mọi cặp khác bị từ chối):
 * <ul>
 *   <li>{@code DRAFT → PENDING_APPROVAL}: gửi duyệt;</li>
 *   <li>{@code DRAFT → APPROVED}: gửi duyệt nhưng luồng duyệt không đòi ai duyệt;</li>
 *   <li>{@code PENDING_APPROVAL → DRAFT}: người duyệt trả về để sửa;</li>
 *   <li>{@code PENDING_APPROVAL → APPROVED}: duyệt đủ cấp (số chứng từ cấp ở bước này);</li>
 *   <li>{@code APPROVED → POSTED}: ghi sổ.</li>
 * </ul>
 * Không có đường lùi từ {@code APPROVED} hay {@code POSTED} (trigger {@code plt.forbid_status_regression} chặn ở database,
 * {@code MEP04}) và không có trạng thái "đã xóa": đã duyệt thì hủy bằng chứng từ đảo.
 */
public enum DocumentStatus {

    /** Nháp: còn sửa, xóa được; chưa có số chứng từ. */
    DRAFT("Nháp"),

    /** Chờ duyệt: đã gửi, chưa đủ cấp duyệt; không sửa nội dung. */
    PENDING_APPROVAL("Chờ duyệt"),

    /** Đã duyệt: đã có số chứng từ; không sửa, không xóa. */
    APPROVED("Đã duyệt"),

    /** Đã ghi sổ: đã có mã băm nội dung; không sửa, không xóa, chỉ lập chứng từ đảo. */
    POSTED("Đã ghi sổ");

    private final String label;

    DocumentStatus(String label) {
        this.label = label;
    }

    /** Tên tiếng Việt của trạng thái ({@code docs/thuat-ngu.md}), dùng trong thông điệp cho người dùng. */
    public String label() {
        return label;
    }

    /** Chuyển từ trạng thái này sang {@code target} có hợp lệ không (chỉ năm cặp ở Javadoc của enum là {@code true}). */
    public boolean canTransitionTo(DocumentStatus target) {
        return switch (this) {
            case DRAFT -> target == PENDING_APPROVAL || target == APPROVED;
            case PENDING_APPROVAL -> target == DRAFT || target == APPROVED;
            case APPROVED -> target == POSTED;
            case POSTED -> false;
        };
    }
}
