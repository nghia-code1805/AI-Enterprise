package vn.mep.platform.internal.document;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.TenantContext;

/**
 * Cài đặt {@link DocumentLifecycle} (mục 12.2, ADR 0017). Mọi hàm chạy trong transaction của người gọi
 * ({@code Propagation.MANDATORY}): không có transaction thì {@code IllegalTransactionStateException}; transaction chỉ đọc
 * ({@code readOnly = true}) thì {@code IllegalStateException}, vì Hibernate không flush trong transaction chỉ đọc nên chứng
 * từ đổi trong bộ nhớ mà database không đổi, không báo lỗi.
 * <p>
 * Cả bốn hàm đều kiểm chứng từ đã lưu và thuộc tenant của phiên ({@code IllegalStateException} khi sai: lỗi lập trình) trước
 * khi làm gì khác. Các quy tắc còn lại, theo thứ tự kiểm:
 * <ol>
 *   <li><b>Trạng thái nguồn</b>: sai thì {@code DOCUMENT_INVALID_STATE} (409), chứng từ không đổi;</li>
 *   <li><b>Tách nhiệm</b> (mục 10.3): người duyệt trùng {@code createdBy} thì {@code SELF_APPROVAL} (403), kiểm trước khi hỏi
 *       luồng duyệt;</li>
 *   <li><b>Luồng duyệt</b> ({@link ApprovalFlowResolver}) quyết định còn cấp phải duyệt hay đã đủ;</li>
 *   <li><b>Đủ cấp</b>: cấp số ({@link DocumentNumberAllocator}, cùng transaction, theo tenant + loại + năm của ngày chứng từ) và
 *       tính hạn lưu theo {@code RetentionClass}; số được cấp <b>chỉ lúc duyệt</b>, chứng từ nháp không có số.</li>
 * </ol>
 * Hai điểm mở rộng lấy qua {@link ObjectProvider#getIfAvailable(java.util.function.Supplier)} tại mỗi lần gọi; chưa cài bản
 * thật (GĐ 0) thì dùng mặc định: {@link UnconfiguredDocumentNumberAllocator} (từ chối cấp số, 503) và
 * {@link SingleStepApprovalFlowResolver} (một cấp duyệt).
 * <p>
 * Tenant của lần gọi lấy từ {@link TenantContext} (không từ chứng từ); chứng từ thuộc tenant khác thì
 * {@code IllegalStateException}. Hàm không tự ghi outbox hay nhật ký: nhật ký thay đổi do Hibernate ghi khi flush (đổi
 * {@code status}, {@code docNo}… của thực thể {@code @AuditTrail}), outbox do module nghiệp vụ gọi {@code PlatformApi.publish}.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class DefaultDocumentLifecycle implements DocumentLifecycle {

    private final ObjectProvider<DocumentNumberAllocator> allocators;
    private final ObjectProvider<ApprovalFlowResolver> flows;
    private final ContentHasher hasher;

    DefaultDocumentLifecycle(
            ObjectProvider<DocumentNumberAllocator> allocators,
            ObjectProvider<ApprovalFlowResolver> flows,
            ContentHasher hasher) {
        this.allocators = allocators;
        this.flows = flows;
        this.hasher = hasher;
    }

    @Override
    public DocumentStatus submit(DocumentEntity document) {
        requireWritableTransaction();
        DocumentRef ref = refOf(document);
        requireStatus(document, DocumentStatus.DRAFT, "gửi duyệt");
        if (flow().onSubmit(ref) == ApprovalOutcome.PENDING) {
            document.markSubmitted();
        } else {
            // Luồng không đòi ai duyệt: nháp đi thẳng tới Đã duyệt, được cấp số ngay.
            approveAndNumber(document, ref);
        }
        return document.getStatus();
    }

    @Override
    public DocumentStatus approve(DocumentEntity document) {
        requireWritableTransaction();
        DocumentRef ref = refOf(document);
        requireStatus(document, DocumentStatus.PENDING_APPROVAL, "duyệt");
        CurrentUser approver = CurrentUser.require();
        // Mục 10.3: người lập không tự duyệt. Chặn trước khi hỏi luồng duyệt để không ghi bước duyệt của người không có
        // quyền.
        if (approver.userId().equals(ref.createdBy())) {
            throw new BusinessException(
                    DocumentErrorCode.SELF_APPROVAL,
                    "Người lập chứng từ không được tự duyệt chứng từ của mình. Hãy nhờ người khác duyệt.");
        }
        if (flow().onApprove(ref, approver.userId()) == ApprovalOutcome.APPROVED) {
            approveAndNumber(document, ref);
        }
        // Còn cấp duyệt sau: chứng từ ở lại Chờ duyệt.
        return document.getStatus();
    }

    @Override
    public DocumentStatus returnToDraft(DocumentEntity document) {
        requireWritableTransaction();
        refOf(document);
        requireStatus(document, DocumentStatus.PENDING_APPROVAL, "trả về nháp");
        document.markReturnedToDraft();
        return document.getStatus();
    }

    @Override
    public DocumentStatus markPosted(DocumentEntity document) {
        requireWritableTransaction();
        refOf(document);
        requireStatus(document, DocumentStatus.APPROVED, "ghi sổ");
        document.markPosted(hasher.sha256Hex(document.contentForHash()));
        return document.getStatus();
    }

    /** Chuyển sang Đã duyệt: cấp số theo ngày chứng từ, đặt hạn lưu theo lớp lưu trữ (rỗng khi lưu vĩnh viễn). */
    private void approveAndNumber(DocumentEntity document, DocumentRef ref) {
        String docNo = allocator().allocate(ref.tenantId(), ref.documentType(), ref.docDate());
        LocalDate retentionUntil =
                document.getRetentionClass().retentionUntil(ref.docDate()).orElse(null);
        document.markApproved(docNo, retentionUntil);
    }

    /**
     * Transaction chỉ đọc không flush: đổi trạng thái ở đây chỉ đổi bộ nhớ, database giữ nguyên mà không có lỗi nào.
     *
     * @throws IllegalStateException khi transaction hiện tại là {@code readOnly}
     */
    private static void requireWritableTransaction() {
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException(
                    "Không chuyển trạng thái chứng từ trong transaction chỉ đọc: Hibernate không ghi"
                            + " thay đổi nên chứng từ đổi trong bộ nhớ mà database không đổi. Gọi từ phương thức @Transactional"
                            + " không đặt readOnly.");
        }
    }

    private static void requireStatus(DocumentEntity document, DocumentStatus expected, String action) {
        if (document.getStatus() != expected) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Chỉ chứng từ ở trạng thái " + expected.label() + " mới " + action
                            + " được, nhưng chứng từ đang ở trạng thái "
                            + document.getStatus().label() + ".");
        }
    }

    /**
     * Thông tin chứng từ cho luồng duyệt và bộ cấp số. Chứng từ phải đã lưu (có id, người lập) và thuộc tenant của phiên.
     *
     * @throws IllegalStateException khi chứng từ chưa lưu, hoặc thuộc tenant khác tenant của phiên
     */
    private static DocumentRef refOf(DocumentEntity document) {
        UUID tenantId = TenantContext.requireTenantId();
        UUID owner = document.getTenantId();
        if (owner != null && !owner.equals(tenantId)) {
            throw new IllegalStateException("Chứng từ thuộc tenant " + owner + " nhưng phiên hiện tại chạy dưới tenant "
                    + tenantId + ": không được chuyển trạng thái chéo tenant.");
        }
        UUID createdBy = document.getCreatedBy();
        if (createdBy == null) {
            throw new IllegalStateException("Chứng từ " + document.documentType()
                    + " chưa được lưu nên chưa có người lập: lưu chứng từ trước khi chuyển trạng thái.");
        }
        return new DocumentRef(
                tenantId,
                document.documentType(),
                document.requireId(),
                createdBy,
                document.getOrgUnitId(),
                document.getDocDate());
    }

    private DocumentNumberAllocator allocator() {
        return allocators.getIfAvailable(UnconfiguredDocumentNumberAllocator::new);
    }

    private ApprovalFlowResolver flow() {
        return flows.getIfAvailable(SingleStepApprovalFlowResolver::new);
    }
}
