package vn.mep.platform;

import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * Vòng đời chung của mọi chứng từ (mục 12.2, ADR 0017): Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ. Module nghiệp vụ gọi
 * interface này để chuyển trạng thái chứng từ kế thừa {@link DocumentEntity}; không gọi {@code DocumentEntity.mark…}
 * trực tiếp (quy tắc kiến trúc {@code DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE}).
 * <p>
 * <b>Mọi hàm phải chạy trong một transaction đang mở</b> ({@code Propagation.MANDATORY}, ném
 * {@code IllegalTransactionStateException} nếu không): trạng thái, số chứng từ và các thay đổi khác của người gọi cùng
 * được ghi hoặc cùng mất. Chứng từ truyền vào phải là thực thể đã lưu (có {@code id}) và đang được quản lý trong
 * transaction đó; hàm đổi trạng thái của chính đối tượng này, {@code version} tăng khi flush.
 * <p>
 * <b>Từ chối transaction chỉ đọc</b> ({@code @Transactional(readOnly = true)} hoặc transaction đã đặt {@code readOnly}):
 * ném {@code IllegalStateException} (lỗi lập trình, không phải lỗi nghiệp vụ). Hibernate không flush trong transaction
 * chỉ đọc, nên nếu không chặn thì trạng thái chỉ đổi trong bộ nhớ còn database không đổi, và không có lỗi nào báo. Cả bốn
 * hàm còn kiểm chứng từ đã lưu và thuộc tenant của phiên ({@code TenantContext}); sai thì cũng {@code IllegalStateException}.
 * <p>
 * <b>Không tự ghi outbox:</b> module nghiệp vụ gọi {@link PlatformApi#publish} với sự kiện của mình (ví dụ
 * {@code sal.SalesOrderApproved}) trong cùng transaction, dựa vào trạng thái hàm này trả về. Ai gọi {@link #markPosted} cho
 * chứng từ nghiệp vụ vẫn là điểm chưa chốt của GĐ 1 (accounting không được sửa dữ liệu nghiệp vụ).
 * <p>
 * <b>Kiểm quyền</b> ({@code @PreAuthorize}) là việc của service gọi vào: hàm ở đây chỉ kiểm quy tắc của khung chứng từ
 * (trạng thái nguồn, tách nhiệm người lập – người duyệt). Lỗi nghiệp vụ là {@code BusinessException} với mã
 * {@code DocumentErrorCode}: {@code DOCUMENT_INVALID_STATE} (409), {@code SELF_APPROVAL} (403),
 * {@code SEPARATION_VIOLATION} (403), {@code APPROVER_NOT_ELIGIBLE} (403), {@code NUMBERING_UNAVAILABLE} (503).
 */
public interface DocumentLifecycle {

    /**
     * Gửi duyệt chứng từ nháp. Luồng duyệt quyết định chứng từ chờ duyệt ({@code PENDING_APPROVAL}) hay không cần ai duyệt:
     * trường hợp sau chứng từ đi thẳng tới {@code APPROVED} và được cấp số ngay trong lần gọi này.
     *
     * @return trạng thái mới của chứng từ
     * @throws vn.mep.platform.kernel.BusinessException {@code DOCUMENT_INVALID_STATE} khi chứng từ không phải nháp;
     *     {@code NUMBERING_UNAVAILABLE} khi cần cấp số mà chưa cấp được
     */
    DocumentStatus submit(DocumentEntity document);

    /**
     * Người dùng hiện tại duyệt chứng từ đang chờ. Người duyệt không được là người lập ({@code createdBy}). Luồng nhiều
     * cấp: chưa phải cấp cuối thì chứng từ vẫn {@code PENDING_APPROVAL}; đủ cấp thì {@code APPROVED}, được cấp số theo
     * tenant + loại + năm của ngày chứng từ và đặt hạn lưu theo lớp lưu trữ.
     *
     * @return trạng thái sau lần duyệt này ({@code PENDING_APPROVAL} hoặc {@code APPROVED})
     * @throws vn.mep.platform.kernel.BusinessException {@code DOCUMENT_INVALID_STATE} khi chứng từ không đang chờ duyệt;
     *     {@code SELF_APPROVAL} khi người duyệt là người lập; {@code SEPARATION_VIOLATION} khi người duyệt đã sửa, trình, trả
     *     về hoặc duyệt một cấp khác của chứng từ (theo mức tách nhiệm của loại chứng từ); {@code APPROVER_NOT_ELIGIBLE} khi
     *     người duyệt không giữ vai trò của cấp hiện tại; {@code NUMBERING_UNAVAILABLE} khi chưa cấp được số
     * @throws IllegalStateException khi không có người dùng đăng nhập trong phiên
     */
    DocumentStatus approve(DocumentEntity document);

    /**
     * Như {@link #approve(DocumentEntity)} nhưng người duyệt xin dùng <b>ngoại lệ tách nhiệm</b> (ADR 0022) khi đã sửa, trình
     * hoặc trả về chứng từ này. Người đã duyệt một cấp khác của chứng từ vẫn bị từ chối, có hay không có ngoại lệ (một người
     * không duyệt hai cấp). Ngoại lệ chỉ có hiệu lực khi tenant đã bật cài đặt
     * {@code separation.director-exception.enabled}, người duyệt giữ quyền {@code platform.separation-exception:approve} và
     * {@code reason} dài từ 10 đến 500 ký tự; khi đó lần duyệt ghi một dòng {@code plt.separation_exception} (lên báo cáo hậu
     * kiểm) và dòng lịch sử mang ý kiến {@code SEPARATION_EXCEPTION}. Không có xung đột thì {@code reason} bị bỏ qua và lần
     * duyệt như thường. Ngoại lệ <b>không</b> bỏ ràng buộc người lập không tự duyệt.
     *
     * @throws vn.mep.platform.kernel.BusinessException như {@link #approve(DocumentEntity)}, và {@code SEPARATION_VIOLATION}
     *     khi có xung đột mà ngoại lệ không đủ điều kiện
     */
    DocumentStatus approve(DocumentEntity document, String reason);

    /**
     * Trả chứng từ đang chờ duyệt về nháp để người lập sửa tiếp. Không cấp số.
     *
     * @return {@code DRAFT}
     * @throws vn.mep.platform.kernel.BusinessException {@code DOCUMENT_INVALID_STATE} khi chứng từ không đang chờ duyệt
     */
    DocumentStatus returnToDraft(DocumentEntity document);

    /**
     * Ghi sổ chứng từ đã duyệt: tính SHA-256 của {@code contentForHash()} và đặt vào chứng từ; từ đây database chặn mọi sửa
     * đổi (chỉ lập chứng từ đảo). Không cần người dùng đăng nhập nên worker gọi được.
     *
     * @return {@code POSTED}
     * @throws vn.mep.platform.kernel.BusinessException {@code DOCUMENT_INVALID_STATE} khi chứng từ chưa được duyệt hoặc đã
     *     ghi sổ
     */
    DocumentStatus markPosted(DocumentEntity document);
}
