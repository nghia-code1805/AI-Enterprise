package vn.mep.platform.internal.approval;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.document.ApprovalFlowResolver;
import vn.mep.platform.internal.document.ApprovalFlows;
import vn.mep.platform.internal.document.ApprovalOutcome;
import vn.mep.platform.internal.document.ApprovalStep;
import vn.mep.platform.internal.document.ApproverRoles;
import vn.mep.platform.internal.document.DocumentRef;
import vn.mep.platform.internal.iam.Role;
import vn.mep.platform.internal.iam.RoleRepository;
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

    /** Thứ tự chọn luồng: ưu tiên cao nhất, rồi cận dưới cao nhất (không có cận dưới xếp cuối), rồi id. */
    private static final Comparator<ApprovalFlow> PREFERENCE = Comparator.comparingInt(ApprovalFlow::getPriority)
            .reversed()
            .thenComparing(ApprovalFlow::getMinAmount, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(flow -> flow.requireId().toString());

    private final ApprovalFlowRepository flows;
    private final ApprovalFlowLevelRepository levels;
    private final RoleRepository roles;
    private final ApproverRoles approverRoles;

    ConfiguredApprovalFlowResolver(
            ApprovalFlowRepository flows,
            ApprovalFlowLevelRepository levels,
            RoleRepository roles,
            ApproverRoles approverRoles) {
        this.flows = flows;
        this.levels = levels;
        this.roles = roles;
        this.approverRoles = approverRoles;
    }

    @Override
    public ApprovalOutcome onSubmit(DocumentRef ref) {
        // Luồng nào cũng có ít nhất một cấp (service từ chối luồng rỗng) và không luồng nào thì dùng một cấp mặc định,
        // trừ chứng từ đòi luồng đã cấu hình (GĐ 2, D-9).
        if (ref.requiresConfiguredFlow()
                && load(Set.of(ref.approvalFlowType())).step(ref).flowMissing()) {
            throw missingFlow(ref);
        }
        return ApprovalOutcome.PENDING;
    }

    @Override
    public ApprovalOutcome onApprove(DocumentRef ref, UUID approverId) {
        ApprovalStep step = load(Set.of(ref.approvalFlowType())).step(ref);
        if (step.flowMissing()) {
            // Luồng bị ngừng dùng hoặc đổi khoảng giá trị sau lúc trình: không rơi về một cấp không kiểm vai trò.
            throw missingFlow(ref);
        }
        ApprovalStep.LevelRole role = step.role();
        if (role != null && !approverRoles.heldBy(approverId).holds(role.roleId(), ref.orgUnitId())) {
            throw new BusinessException(
                    DocumentErrorCode.APPROVER_NOT_ELIGIBLE,
                    "Người duyệt không giữ vai trò của cấp duyệt " + role.levelNo() + " trong luồng \""
                            + role.flowName() + "\" ở đơn vị của chứng từ.");
        }
        return step.isLast() ? ApprovalOutcome.APPROVED : ApprovalOutcome.PENDING;
    }

    @Override
    public ApprovalFlows load(Set<String> flowTypes) {
        if (flowTypes.isEmpty()) {
            return ApprovalStep::withoutFlow;
        }
        Map<String, List<ApprovalFlow>> byType = flows.findByDocTypeInAndActiveTrue(flowTypes).stream()
                .collect(Collectors.groupingBy(ApprovalFlow::getDocType));
        List<UUID> flowIds = byType.values().stream()
                .flatMap(List::stream)
                .map(ApprovalFlow::requireId)
                .toList();
        List<ApprovalFlowLevel> allLevels = flowIds.isEmpty() ? List.of() : levels.findByFlowIdIn(flowIds);
        Map<UUID, List<ApprovalFlowLevel>> byFlow = allLevels.stream()
                .sorted(Comparator.comparingInt(ApprovalFlowLevel::getLevelNo))
                .collect(Collectors.groupingBy(ApprovalFlowLevel::getFlowId));
        Set<UUID> roleIds = allLevels.stream().map(ApprovalFlowLevel::getRoleId).collect(Collectors.toSet());
        Map<UUID, String> roleNames = roleIds.isEmpty()
                ? Map.of()
                : roles.findAllById(roleIds).stream().collect(Collectors.toMap(Role::requireId, Role::getName));
        return ref -> select(ref, byType.getOrDefault(ref.approvalFlowType(), List.of()))
                .map(flow -> step(ref, flow, byFlow.getOrDefault(flow.requireId(), List.of()), roleNames))
                .orElseGet(() -> ApprovalStep.withoutFlow(ref));
    }

    private static ApprovalStep step(
            DocumentRef ref, ApprovalFlow flow, List<ApprovalFlowLevel> ordered, Map<UUID, String> roleNames) {
        // Cấp thêm của chứng từ (ADR 0036) và trường hợp luồng được chọn lại ở mỗi lần duyệt nên có thể đã đổi sau khi
        // chứng
        // từ đi qua các cấp ấy (rút bớt cấp, hoặc luồng ngắn hơn có ưu tiên cao hơn) đều rơi vào "quá cấp cuối của
        // luồng":
        // người duyệt vẫn phải giữ vai trò của cấp cuối của luồng hiện hành, để đổi cấu hình không thành đường vòng qua
        // kiểm
        // vai trò.
        int roleLevel = Math.min(ref.currentLevel(), ordered.size());
        UUID roleId = ordered.get(roleLevel - 1).getRoleId();
        return new ApprovalStep(
                ref.currentLevel(),
                ordered.size() + ref.extraLevels(),
                new ApprovalStep.LevelRole(roleId, roleNames.getOrDefault(roleId, ""), roleLevel, flow.getName()),
                false);
    }

    /**
     * Luồng áp dụng cho chứng từ trong số các luồng đang dùng của loại; rỗng khi không luồng nào khớp. Chứng từ có giá trị thì khớp khoảng
     * {@code [min, max)}; không có giá trị thì chỉ khớp luồng không giới hạn.
     */
    private static Optional<ApprovalFlow> select(DocumentRef ref, List<ApprovalFlow> candidates) {
        return candidates.stream().filter(flow -> covers(flow, ref.amount())).min(PREFERENCE);
    }

    private static boolean covers(ApprovalFlow flow, @Nullable BigDecimal amount) {
        BigDecimal min = flow.getMinAmount();
        BigDecimal max = flow.getMaxAmount();
        if (amount == null) {
            return min == null && max == null;
        }
        return (min == null || min.compareTo(amount) <= 0) && (max == null || max.compareTo(amount) > 0);
    }

    private static BusinessException missingFlow(DocumentRef ref) {
        return new BusinessException(
                DocumentErrorCode.APPROVAL_FLOW_MISSING,
                "Chứng từ phải duyệt theo luồng loại \"" + ref.approvalFlowType()
                        + "\" nhưng doanh nghiệp chưa có luồng nào đang dùng khớp loại và giá trị của chứng từ: cấu hình ở"
                        + " /api/approval-flows rồi trình lại.");
    }
}
