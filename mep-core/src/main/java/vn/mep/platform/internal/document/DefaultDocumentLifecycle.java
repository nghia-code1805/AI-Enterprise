package vn.mep.platform.internal.document;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.internal.setting.TenantSettingKey;
import vn.mep.platform.internal.setting.TenantSettingService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StepUp;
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
 *   <li><b>Tách nhiệm</b> (mục 10.3, ADR 0022): người duyệt trùng {@code createdBy} thì {@code SELF_APPROVAL} (403); rồi theo
 *       mức tách nhiệm của loại chứng từ ({@code SeparationLevel}), người đã trình, trả về, sửa hoặc duyệt một cấp khác của chứng
 *       từ thì {@code SEPARATION_VIOLATION} (403), trừ khi dùng ngoại lệ của Giám đốc ({@link #approve(DocumentEntity, String)});
 *       cả hai kiểm trước khi hỏi luồng duyệt;</li>
 *   <li><b>Luồng duyệt</b> ({@link ApprovalFlowResolver}) quyết định còn cấp phải duyệt hay đã đủ, và người duyệt có giữ vai trò
 *       của cấp hiện tại không ({@code APPROVER_NOT_ELIGIBLE}); mỗi lần trình, trả về và duyệt ghi một dòng
 *       {@code plt.document_event} cùng transaction;</li>
 *   <li><b>Đủ cấp</b>: cấp số ({@link DocumentNumberAllocator}, cùng transaction, theo tenant + loại + năm của ngày chứng từ) và
 *       tính hạn lưu theo {@code RetentionClass}; số được cấp <b>chỉ lúc duyệt</b>, chứng từ nháp không có số.</li>
 * </ol>
 * Hai điểm mở rộng lấy qua {@link ObjectProvider#getIfAvailable(java.util.function.Supplier)} tại mỗi lần gọi; bản thật là
 * {@code DatabaseDocumentNumberAllocator} (ADR 0025) và {@code ConfiguredApprovalFlowResolver} (ADR 0022). Context không có bean
 * nào thì dùng mặc định: {@link UnconfiguredDocumentNumberAllocator} (từ chối cấp số, 503) và
 * {@link SingleStepApprovalFlowResolver} (một cấp duyệt).
 * <p>
 * Tenant của lần gọi lấy từ {@link TenantContext} (không từ chứng từ); chứng từ thuộc tenant khác thì
 * {@code IllegalStateException}. Hàm không tự ghi outbox hay nhật ký: nhật ký thay đổi do Hibernate ghi khi flush (đổi
 * {@code status}, {@code docNo}… của thực thể {@code @AuditTrail}), outbox do module nghiệp vụ gọi {@code PlatformApi.publish}.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class DefaultDocumentLifecycle implements DocumentLifecycle {

    /** Quyền xác nhận ngoại lệ tách nhiệm (Giám đốc). */
    static final String EXCEPTION_PERMISSION = "platform.separation-exception:approve";

    static final int MIN_REASON_LENGTH = 10;
    static final int MAX_REASON_LENGTH = 500;

    private final ObjectProvider<DocumentNumberAllocator> allocators;
    private final ObjectProvider<ApprovalFlowResolver> flows;
    private final ContentHasher hasher;
    private final DocumentEventStore events;
    private final SeparationExceptionStore exceptions;
    private final TenantSettingService settings;
    private final EntityManager entityManager;
    private final ObjectProvider<StepUp> stepUp;

    DefaultDocumentLifecycle(
            ObjectProvider<DocumentNumberAllocator> allocators,
            ObjectProvider<ApprovalFlowResolver> flows,
            ContentHasher hasher,
            DocumentEventStore events,
            SeparationExceptionStore exceptions,
            TenantSettingService settings,
            EntityManager entityManager,
            ObjectProvider<StepUp> stepUp) {
        this.allocators = allocators;
        this.flows = flows;
        this.hasher = hasher;
        this.events = events;
        this.exceptions = exceptions;
        this.settings = settings;
        this.entityManager = entityManager;
        this.stepUp = stepUp;
    }

    /**
     * Khóa dòng chứng từ ({@code SELECT … FOR UPDATE}) <b>trước khi đọc lịch sử</b>. Duyệt một cấp giữa chừng không sửa cột
     * nào của chứng từ nên khóa lạc quan không chặn được hai lần duyệt đồng thời (hai người cùng giữ vai trò cấp 1, hoặc một
     * người bấm hai lần): cả hai đọc lịch sử trống rồi cùng ghi "duyệt cấp 1", và người thứ ba lọt qua cấp sau. Có khóa này thì
     * lần đến sau chờ lần trước commit rồi mới đọc lịch sử, và nếu chứng từ đã đổi ({@code version}) thì nhận 409.
     */
    private void lockForDecision(DocumentEntity document) {
        try {
            entityManager.lock(document, LockModeType.PESSIMISTIC_WRITE);
        } catch (RuntimeException e) {
            // EntityManager dùng trực tiếp không đi qua bộ dịch ngoại lệ của repository: tự dịch để phiên bản đã đổi ra
            // ObjectOptimisticLockingFailureException (409) thay vì ngoại lệ thô của JPA (500).
            DataAccessException translated = EntityManagerFactoryUtils.convertJpaAccessExceptionIfPossible(e);
            throw translated != null ? translated : e;
        }
    }

    @Override
    public DocumentStatus submit(DocumentEntity document) {
        return submit(document, null);
    }

    @Override
    public DocumentStatus submit(DocumentEntity document, @Nullable String comment) {
        requireWritableTransaction();
        @Nullable String note = normalizeComment(comment, false);
        DocumentRef ref = refOf(document);
        lockForDecision(document);
        requireStatus(document, DocumentStatus.DRAFT, "gửi duyệt");
        events.record(
                ref.tenantId(),
                ref.documentType(),
                ref.documentId(),
                DocumentAction.SUBMIT,
                null,
                actorId(),
                note,
                false);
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
        return approveInternal(document, null, null);
    }

    @Override
    public DocumentStatus approve(DocumentEntity document, @Nullable String comment, @Nullable String exceptionReason) {
        return approveInternal(document, comment, exceptionReason);
    }

    private DocumentStatus approveInternal(
            DocumentEntity document, @Nullable String comment, @Nullable String exceptionReason) {
        requireWritableTransaction();
        @Nullable String note = normalizeComment(comment, false);
        DocumentRef base = refOf(document);
        lockForDecision(document);
        requireStatus(document, DocumentStatus.PENDING_APPROVAL, "duyệt");
        CurrentUser approver = CurrentUser.require();
        // Mục 10.3: người lập không tự duyệt, kể cả khi dùng ngoại lệ. Chặn trước khi hỏi luồng duyệt để không ghi bước
        // duyệt
        // của người không có quyền.
        if (SeparationRules.isCreator(base, approver.userId())) {
            throw new BusinessException(
                    DocumentErrorCode.SELF_APPROVAL,
                    "Người lập chứng từ không được tự duyệt chứng từ của mình. Hãy nhờ người khác duyệt.");
        }
        List<DocumentEvent> history = events.history(base.documentType(), base.documentId());
        DocumentRef ref = base.withApprovedLevels(SeparationRules.approvedLevels(history));
        Set<DocumentAction> conflicts = SeparationRules.conflicts(ref.separationLevel(), approver.userId(), history);
        boolean usesException = !conflicts.isEmpty();
        if (usesException) {
            requireExceptionAllowed(approver, conflicts, exceptionReason);
        }
        if (flow().onApprove(ref, approver.userId()) == ApprovalOutcome.APPROVED) {
            approveAndNumber(document, ref);
        }
        events.record(
                ref.tenantId(),
                ref.documentType(),
                ref.documentId(),
                DocumentAction.APPROVE,
                ref.currentLevel(),
                approver.userId(),
                note,
                usesException);
        if (usesException) {
            exceptions.record(
                    ref.tenantId(),
                    ref.documentType(),
                    ref.documentId(),
                    ref.currentLevel(),
                    approver.userId(),
                    conflicts,
                    exceptionReason == null ? "" : exceptionReason.strip());
        }
        // Còn cấp duyệt sau: chứng từ ở lại Chờ duyệt.
        return document.getStatus();
    }

    /**
     * Người duyệt có xung đột tách nhiệm: chỉ qua được khi tenant đã bật ngoại lệ, người duyệt giữ quyền xác nhận và có lý do.
     * Thiếu một điều kiện thì {@code SEPARATION_VIOLATION}, {@code errors[]} liệt kê các hành động xung đột.
     */
    private void requireExceptionAllowed(
            CurrentUser approver, Set<DocumentAction> conflicts, @Nullable String exceptionReason) {
        List<FieldViolation> violations = conflicts.stream()
                .map(action -> new FieldViolation("separation", describe(action)))
                .toList();
        String why;
        if (conflicts.contains(DocumentAction.APPROVE)) {
            // ADR 0022 mục 4: ngoại lệ chỉ bỏ ràng buộc "đã sửa hoặc trình"; một người không duyệt hai cấp của một
            // chứng từ.
            why = "Một người không được duyệt hai cấp của cùng một chứng từ, kể cả bằng ngoại lệ của Giám đốc.";
        } else if (exceptionReason == null) {
            why = "Người duyệt " + describeAll(conflicts) + ", nên không được duyệt chứng từ này.";
        } else if (!settings.booleanValue(TenantSettingKey.SEPARATION_DIRECTOR_EXCEPTION_ENABLED)) {
            why = "Doanh nghiệp chưa bật ngoại lệ tách nhiệm của Giám đốc, nên không duyệt được bằng ngoại lệ.";
        } else if (!approver.hasPermission(EXCEPTION_PERMISSION)) {
            why = "Chỉ người giữ quyền xác nhận ngoại lệ tách nhiệm (Giám đốc) mới duyệt được bằng ngoại lệ.";
        } else if (exceptionReason.strip().length() < MIN_REASON_LENGTH
                || exceptionReason.strip().length() > MAX_REASON_LENGTH) {
            why = "Lý do ngoại lệ tách nhiệm phải dài từ " + MIN_REASON_LENGTH + " đến " + MAX_REASON_LENGTH
                    + " ký tự.";
        } else {
            // Đủ bốn điều kiện: người duyệt giữ quyền bằng CurrentUser.hasPermission (không qua @PreAuthorize nên không
            // step-up), nên đòi đăng nhập hai lớp ở đây trước khi cho duyệt bằng ngoại lệ (ADR 0023).
            stepUp.getObject().require();
            return;
        }
        throw new BusinessException(DocumentErrorCode.SEPARATION_VIOLATION, why, violations);
    }

    private static String describe(DocumentAction action) {
        return switch (action) {
            case EDIT -> "Người duyệt đã sửa chứng từ hoặc dòng của nó";
            case SUBMIT -> "Người duyệt đã trình chứng từ này";
            case RETURN -> throw neverConflicts();
            case APPROVE -> "Người duyệt đã duyệt một cấp khác của chứng từ này";
        };
    }

    private static String describeAll(Set<DocumentAction> conflicts) {
        return conflicts.stream()
                .map(action -> switch (action) {
                    case EDIT -> "đã sửa chứng từ";
                    case SUBMIT -> "đã trình chứng từ";
                    case RETURN -> throw neverConflicts();
                    case APPROVE -> "đã duyệt một cấp khác";
                })
                .collect(Collectors.joining(", "));
    }

    private static IllegalStateException neverConflicts() {
        return new IllegalStateException("Trả về nháp không phải xung đột tách nhiệm (ADR 0022)");
    }

    @Override
    public DocumentStatus returnToDraft(DocumentEntity document, @Nullable String comment) {
        requireWritableTransaction();
        @Nullable String note = normalizeComment(comment, true);
        DocumentRef ref = refOf(document);
        lockForDecision(document);
        requireStatus(document, DocumentStatus.PENDING_APPROVAL, "trả về nháp");
        events.record(
                ref.tenantId(),
                ref.documentType(),
                ref.documentId(),
                DocumentAction.RETURN,
                null,
                actorId(),
                note,
                false);
        document.markReturnedToDraft();
        return document.getStatus();
    }

    @Override
    public List<DocumentHistoryEntry> history(DocumentEntity document) {
        DocumentRef ref = refOf(document);
        return events.history(ref.documentType(), ref.documentId()).stream()
                .map(event -> new DocumentHistoryEntry(
                        DocumentHistoryEntry.Action.valueOf(event.action().name()),
                        event.levelNo(),
                        event.actorId(),
                        event.occurredAt(),
                        event.comment(),
                        event.separationException()))
                .toList();
    }

    @Override
    public Set<UUID> approvedBy(UUID userId, String documentType, Collection<UUID> documentIds) {
        return events.approvedBy(userId, documentType, documentIds);
    }

    /**
     * Ý kiến của người thao tác (ADR 0026): bỏ khoảng trắng hai đầu, chuỗi trống là không có. Kiểm trước mọi việc khác để lỗi
     * nhập liệu (400) đến trước lỗi trạng thái (409) và chứng từ không bị khóa vô ích.
     *
     * Độ dài đếm theo ký tự (code point) như {@code varchar(500)}, không theo đơn vị UTF-16.
     *
     * @param required {@code true} khi ý kiến bắt buộc (trả về nháp)
     */
    private static @Nullable String normalizeComment(@Nullable String comment, boolean required) {
        @Nullable String note = comment == null ? null : comment.strip();
        if (note != null && note.isEmpty()) {
            note = null;
        }
        if (note == null && required) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Cần ghi ý kiến (lý do) khi trả chứng từ về nháp để người lập biết phải sửa gì.",
                    List.of(new FieldViolation("comment", "Bắt buộc khi trả về nháp")));
        }
        if (note != null && note.codePointCount(0, note.length()) > MAX_COMMENT_LENGTH) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Ý kiến dài tối đa " + MAX_COMMENT_LENGTH + " ký tự.",
                    List.of(new FieldViolation("comment", "Tối đa " + MAX_COMMENT_LENGTH + " ký tự")));
        }
        return note;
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
        String docNo = allocator().allocate(ref.tenantId(), ref.documentType(), document.numberPrefix(), ref.docDate());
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
    static DocumentRef refOf(DocumentEntity document) {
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
        if (document.extraApprovalLevels() > 0 && !document.separationLevel().blocksWorkflowActors()) {
            throw new IllegalStateException("Chứng từ " + document.documentType()
                    + " có cấp duyệt thêm nên mức tách nhiệm phải là WORKFLOW hoặc FULL (ADR 0036).");
        }
        return new DocumentRef(
                tenantId,
                document.documentType(),
                document.requireId(),
                createdBy,
                document.getOrgUnitId(),
                document.getDocDate(),
                document.separationLevel(),
                document.approvalAmount(),
                0,
                document.extraApprovalLevels(),
                document.approvalFlowType(),
                document.requiresConfiguredFlow());
    }

    /** Người thực hiện hành động: người dùng của phiên, hoặc người dùng hệ thống khi chạy ngoài phạm vi người dùng (job). */
    private static UUID actorId() {
        return TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID);
    }

    private DocumentNumberAllocator allocator() {
        return allocators.getIfAvailable(UnconfiguredDocumentNumberAllocator::new);
    }

    private ApprovalFlowResolver flow() {
        return flows.getIfAvailable(SingleStepApprovalFlowResolver::new);
    }
}
