package vn.mep.platform.internal.approval;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.document.ApprovalFlowResolver;
import vn.mep.platform.internal.document.ApprovalOutcome;
import vn.mep.platform.internal.document.DocumentRef;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;

/**
 * Cài đặt thật của {@link ApprovalFlowResolver} theo {@code plt.approval_flow} (mục 10.4, ADR 0022), thay luồng một cấp mặc
 * định của khung chứng từ. Luồng được chọn <b>lại ở mỗi lần gọi</b> theo loại và giá trị của chứng từ, nên đổi cấu hình giữa
 * chừng áp cho chứng từ đang chờ từ lần duyệt sau; không có luồng nào khớp thì dùng đúng một cấp, không kiểm vai trò (như
 * luồng mặc định của M5: người giữ quyền duyệt ở service là đủ).
 * <p>
 * Cấp đang chờ là {@link DocumentRef#currentLevel()}; người duyệt phải giữ vai trò của cấp đó ({@code user_role}, toàn tenant
 * hoặc đúng đơn vị của chứng từ) và hồ sơ còn {@code ACTIVE}, nếu không thì {@code APPROVER_NOT_ELIGIBLE}. Chạy trong
 * transaction của khung chứng từ ({@code MANDATORY}).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class ConfiguredApprovalFlowResolver implements ApprovalFlowResolver {

    private final ApprovalFlowRepository flows;
    private final ApprovalFlowLevelRepository levels;
    private final JdbcClient jdbc;

    ConfiguredApprovalFlowResolver(ApprovalFlowRepository flows, ApprovalFlowLevelRepository levels, JdbcClient jdbc) {
        this.flows = flows;
        this.levels = levels;
        this.jdbc = jdbc;
    }

    @Override
    public ApprovalOutcome onSubmit(DocumentRef ref) {
        // Luồng nào cũng có ít nhất một cấp (service từ chối luồng rỗng) và không luồng nào thì dùng một cấp mặc định,
        // trừ chứng từ đòi luồng đã cấu hình (GĐ 2, D-9).
        if (ref.requiresConfiguredFlow() && select(ref).isEmpty()) {
            throw missingFlow(ref);
        }
        return ApprovalOutcome.PENDING;
    }

    @Override
    public ApprovalOutcome onApprove(DocumentRef ref, UUID approverId) {
        Optional<ApprovalFlow> flow = select(ref);
        if (flow.isEmpty()) {
            if (ref.requiresConfiguredFlow()) {
                // Luồng bị ngừng dùng hoặc đổi khoảng giá trị sau lúc trình: không rơi về một cấp không kiểm vai trò.
                throw missingFlow(ref);
            }
            // Không luồng nào khớp: một cấp không kiểm vai trò, cộng các cấp thêm của chứng từ (ADR 0036).
            return ref.currentLevel() > ref.extraLevels() ? ApprovalOutcome.APPROVED : ApprovalOutcome.PENDING;
        }
        List<ApprovalFlowLevel> ordered =
                levels.findByFlowIdOrderByLevelNo(flow.get().requireId());
        int current = ref.currentLevel();
        int total = ordered.size() + ref.extraLevels();
        // Cấp thêm của chứng từ (ADR 0036) và trường hợp luồng được chọn lại ở mỗi lần duyệt nên có thể đã đổi sau khi
        // chứng từ đi qua các cấp ấy (rút bớt cấp, hoặc luồng ngắn hơn có ưu tiên cao hơn) đều rơi vào "quá cấp cuối
        // của
        // luồng": người duyệt vẫn phải giữ vai trò của cấp cuối của luồng hiện hành, để đổi cấu hình không thành đường
        // vòng qua kiểm vai trò.
        int roleLevel = Math.min(current, ordered.size());
        requireRole(approverId, ordered.get(roleLevel - 1), roleLevel, flow.get(), ref);
        return current >= total ? ApprovalOutcome.APPROVED : ApprovalOutcome.PENDING;
    }

    private void requireRole(
            UUID approverId, ApprovalFlowLevel level, int levelNo, ApprovalFlow flow, DocumentRef ref) {
        if (!holdsRole(approverId, level.getRoleId(), ref.orgUnitId())) {
            throw new BusinessException(
                    DocumentErrorCode.APPROVER_NOT_ELIGIBLE,
                    "Người duyệt không giữ vai trò của cấp duyệt " + levelNo + " trong luồng \"" + flow.getName()
                            + "\" ở đơn vị của chứng từ.");
        }
    }

    private static BusinessException missingFlow(DocumentRef ref) {
        return new BusinessException(
                DocumentErrorCode.APPROVAL_FLOW_MISSING,
                "Chứng từ phải duyệt theo luồng loại \"" + ref.approvalFlowType()
                        + "\" nhưng doanh nghiệp chưa có luồng nào đang dùng khớp loại và giá trị của chứng từ: cấu hình ở"
                        + " /api/approval-flows rồi trình lại.");
    }

    /** Luồng áp dụng cho chứng từ (theo loại luồng); rỗng khi tenant chưa cấu hình luồng nào khớp. */
    Optional<ApprovalFlow> select(DocumentRef ref) {
        List<ApprovalFlow> matching = ref.amount() == null
                ? flows.matchingWithoutAmount(ref.approvalFlowType())
                : flows.matching(ref.approvalFlowType(), ref.amount());
        return matching.stream().findFirst();
    }

    private boolean holdsRole(UUID userId, UUID roleId, UUID orgUnitId) {
        Long count = jdbc.sql("""
                        select count(*) from plt.user_role ur
                        join plt.app_user u on u.tenant_id = ur.tenant_id and u.id = ur.user_id
                        where ur.user_id = :user and ur.role_id = :role and u.status = 'ACTIVE'
                          and (ur.org_unit_id is null or ur.org_unit_id = :orgUnit)
                        """)
                .param("user", userId)
                .param("role", roleId)
                .param("orgUnit", orgUnitId)
                .query(Long.class)
                .single();
        return count > 0;
    }
}
