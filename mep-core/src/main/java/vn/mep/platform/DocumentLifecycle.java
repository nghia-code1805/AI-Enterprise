package vn.mep.platform;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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
 * <b>Các hàm đổi trạng thái từ chối transaction chỉ đọc</b> ({@code @Transactional(readOnly = true)} hoặc transaction đã
 * đặt {@code readOnly}; riêng {@link #history} chạy được vì không ghi gì):
 * ném {@code IllegalStateException} (lỗi lập trình, không phải lỗi nghiệp vụ). Hibernate không flush trong transaction
 * chỉ đọc, nên nếu không chặn thì trạng thái chỉ đổi trong bộ nhớ còn database không đổi, và không có lỗi nào báo. Mọi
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
 * <p>
 * <b>Ý kiến của người thao tác</b> (mục 10.4, ADR 0026): trình, trả về và duyệt nhận một {@code comment} tối đa
 * {@value #MAX_COMMENT_LENGTH} ký tự (bỏ khoảng trắng hai đầu; chuỗi trống coi như không có) và ghi vào lịch sử cùng dòng hành
 * động. Ý kiến <b>bắt buộc khi trả về nháp</b> (người lập cần biết sửa gì); thiếu hoặc quá dài thì {@code MEP-API-VALIDATION}
 * (400, {@code errors[]} có field {@code comment}), chứng từ không đổi. Lịch sử đọc bằng {@link #history}.
 */
public interface DocumentLifecycle {

    /** Độ dài tối đa của ý kiến (khớp cột {@code plt.document_event.comment}). */
    int MAX_COMMENT_LENGTH = 500;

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
     * Như {@link #submit(DocumentEntity)}, kèm ý kiến của người trình (tùy chọn).
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-API-VALIDATION} khi ý kiến quá dài
     */
    DocumentStatus submit(DocumentEntity document, @Nullable String comment);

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
     * Như {@link #approve(DocumentEntity)} kèm ý kiến của người duyệt (tùy chọn) và, khi cần, lý do xin dùng <b>ngoại lệ tách
     * nhiệm</b> (ADR 0022) vì người duyệt đã sửa, trình hoặc trả về chứng từ này. {@code exceptionReason} khác {@code null}
     * và có xung đột thì lần duyệt <b>tự dùng ngoại lệ</b>; ngoại lệ chỉ có hiệu lực khi tenant đã bật cài đặt
     * {@code separation.director-exception.enabled}, người duyệt giữ quyền {@code platform.separation-exception:approve} và lý
     * do dài từ 10 đến 500 ký tự, khi đó ghi một dòng {@code plt.separation_exception} (lên báo cáo hậu kiểm) và đánh dấu
     * {@code separationException} ở dòng lịch sử. Không có xung đột thì {@code exceptionReason} bị bỏ qua. Người đã duyệt một
     * cấp khác của chứng từ vẫn bị từ chối, có hay không có ngoại lệ (một người không duyệt hai cấp), và ngoại lệ <b>không</b>
     * bỏ ràng buộc người lập không tự duyệt.
     * <p>
     * Ý kiến và lý do ngoại lệ là hai thứ khác nhau: ý kiến hiện ở lịch sử duyệt cho người cùng làm việc, lý do ghi ở
     * {@code plt.separation_exception} cho báo cáo hậu kiểm. Đừng truyền ý kiến vào chỗ của lý do.
     *
     * @throws vn.mep.platform.kernel.BusinessException như {@link #approve(DocumentEntity)}; {@code MEP-API-VALIDATION} khi ý
     *     kiến quá dài; {@code SEPARATION_VIOLATION} khi có xung đột mà ngoại lệ không đủ điều kiện
     */
    DocumentStatus approve(DocumentEntity document, @Nullable String comment, @Nullable String exceptionReason);

    /**
     * Trả chứng từ đang chờ duyệt về nháp để người lập sửa tiếp. Không cấp số. {@code comment} (lý do trả về) là bắt buộc:
     * {@code null} hay chuỗi trống bị từ chối (400) để service chuyển thẳng giá trị client gửi.
     *
     * @return {@code DRAFT}
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-API-VALIDATION} khi thiếu hoặc quá dài ý kiến;
     *     {@code DOCUMENT_INVALID_STATE} khi chứng từ không đang chờ duyệt
     */
    DocumentStatus returnToDraft(DocumentEntity document, @Nullable String comment);

    /**
     * Lịch sử hành động của chứng từ theo thứ tự ghi (sửa, trình, trả về, duyệt từng cấp), mỗi dòng kèm người, thời điểm và ý
     * kiến. Không kiểm quyền: service gọi vào kiểm quyền đọc chứng từ trước khi trả cho client. Chứng từ phải đã lưu và thuộc
     * tenant của phiên; chạy được trong transaction chỉ đọc (ngoại lệ của luật từ chối transaction chỉ đọc
     * ở đầu interface, vì hàm này không ghi gì).
     */
    List<DocumentHistoryEntry> history(DocumentEntity document);

    /**
     * Các chứng từ loại {@code documentType} trong {@code documentIds} mà {@code userId} đã duyệt ít nhất một cấp, kể cả ở lượt trình trước.
     * Không kiểm quyền, như {@link #history}.
     */
    Set<UUID> approvedBy(UUID userId, String documentType, Collection<UUID> documentIds);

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
