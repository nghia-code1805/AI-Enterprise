package vn.mep.platform.internal.document;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.document.DocumentTypeCatalog.DocumentType;
import vn.mep.platform.internal.security.MfaStatus;
import vn.mep.platform.internal.setting.TenantSettingKey;
import vn.mep.platform.internal.setting.TenantSettingService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * Trạng thái duyệt của một chứng từ đối với người đang xem (ADR 0073), để giao diện biết hiện nút nào và nói vì sao không duyệt được. Đọc
 * từ chính chứng từ, không từ mục lục. Chỉ để hiển thị: lúc bấm duyệt, khung chứng từ kiểm lại từ đầu.
 */
@Service
public class DocumentApprovalService {

    private final EntityManager entityManager;
    private final DocumentTypeCatalog types;
    private final DocumentEventStore events;
    private final ObjectProvider<ApprovalFlowResolver> flows;
    private final ApproverRoles approverRoles;
    private final DataScopes scopes;
    private final TenantSettingService settings;
    private final MfaStatus mfa;

    DocumentApprovalService(
            EntityManager entityManager,
            DocumentTypeCatalog types,
            DocumentEventStore events,
            ObjectProvider<ApprovalFlowResolver> flows,
            ApproverRoles approverRoles,
            DataScopes scopes,
            TenantSettingService settings,
            MfaStatus mfa) {
        this.entityManager = entityManager;
        this.types = types;
        this.events = events;
        this.flows = flows;
        this.approverRoles = approverRoles;
        this.scopes = scopes;
        this.settings = settings;
        this.mfa = mfa;
    }

    /**
     * Trạng thái duyệt. Chứng từ không chờ duyệt thì các cấp và lý do để trống, hai nút đều tắt.
     *
     * @param submittedBy      người trình lần gần nhất; null khi chưa trình lần nào
     * @param levelRoleName    vai trò phải giữ ở cấp đang chờ; null khi cấp này không kiểm vai trò
     * @param blockedReason    vì sao người xem không duyệt được; null khi duyệt được
     * @param exceptionAllowed duyệt được bằng ngoại lệ của Giám đốc, kèm lý do
     * @param mfaRequired      việc duyệt này đòi đăng nhập hai lớp; còn hiệu lực hay không thì xem {@code mfa} của {@code /api/me}
     */
    public record DocumentApproval(
            DocumentStatus status,
            UUID createdBy,
            @Nullable UUID submittedBy,
            @Nullable Instant submittedAt,
            @Nullable Integer currentLevel,
            @Nullable Integer totalLevels,
            @Nullable String levelRoleName,
            boolean canApprove,
            boolean canReturn,
            @Nullable ApprovalBlocker blockedReason,
            boolean exceptionAllowed,
            boolean mfaRequired) {}

    /** @throws BusinessException {@code NOT_FOUND} khi không có loại hoặc chứng từ này, hoặc chứng từ nằm ngoài phạm vi (ADR 0074) */
    @Transactional(readOnly = true)
    public DocumentApproval of(String documentType, UUID documentId) {
        CurrentUser user = CurrentUser.require();
        DocumentType type = types.find(documentType).orElseThrow(DocumentApprovalService::notFound);
        boolean approver = user.hasPermission(type.approvePermission());
        if (!approver && !user.hasPermission(type.readPermission())) {
            throw new AccessDeniedException("Thiếu quyền xem loại chứng từ " + documentType);
        }
        DocumentEntity document = entityManager.find(type.entityClass(), documentId);
        if (document == null) {
            throw notFound();
        }
        DocumentRef ref = DefaultDocumentLifecycle.refOf(document);
        Map<String, DataScope> held = scopes.of(Set.of(type.readPermission(), type.approvePermission()));
        UUID related = document.relatedOrgUnitId();
        DataScope readable = held.get(type.readPermission());
        boolean visible = held.values().stream().anyMatch(scope -> scope.contains(ref.orgUnitId()))
                || (related != null && readable != null && readable.contains(related));
        if (!visible) {
            throw notFound();
        }
        List<DocumentEvent> history = events.history(documentType, documentId);
        DocumentEvent submission = history.stream()
                .filter(event -> event.action() == DocumentAction.SUBMIT)
                .reduce((earlier, later) -> later)
                .orElse(null);
        UUID submittedBy = submission == null ? null : submission.actorId();
        Instant submittedAt = submission == null ? null : submission.occurredAt();
        if (document.getStatus() != DocumentStatus.PENDING_APPROVAL) {
            return new DocumentApproval(
                    document.getStatus(),
                    ref.createdBy(),
                    submittedBy,
                    submittedAt,
                    null,
                    null,
                    null,
                    false,
                    false,
                    null,
                    false,
                    false);
        }
        DataScope scope = approver ? held.get(type.approvePermission()) : null;
        ApproverRoles.Held roles = approverRoles.heldBy(user.userId());
        ApprovalFlows approvalFlows =
                flows.getIfAvailable(SingleStepApprovalFlowResolver::new).load(Set.of(ref.approvalFlowType()));
        ApprovalVerdict verdict = ApprovalVerdict.of(ref, history, user.userId(), scope, roles, approvalFlows);
        boolean exceptionAllowed = verdict.onlyWaivableConflict(ref, roles)
                && user.hasPermission(DefaultDocumentLifecycle.EXCEPTION_PERMISSION)
                && settings.booleanValue(TenantSettingKey.SEPARATION_DIRECTOR_EXCEPTION_ENABLED);
        ApprovalStep step = verdict.step();
        ApprovalStep.LevelRole role = step.role();
        return new DocumentApproval(
                document.getStatus(),
                ref.createdBy(),
                submittedBy,
                submittedAt,
                step.currentLevel(),
                Math.max(step.currentLevel(), step.totalLevels()),
                role == null ? null : role.roleName(),
                verdict.approvable(),
                scope != null && scope.contains(ref.orgUnitId()),
                verdict.blocker(),
                exceptionAllowed,
                mfa.enabled()
                        && (exceptionAllowed
                                || document.approvalNeedsStepUp()
                                || mfa.requiresMfa(type.approvePermission())));
    }

    private static BusinessException notFound() {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ.");
    }
}
