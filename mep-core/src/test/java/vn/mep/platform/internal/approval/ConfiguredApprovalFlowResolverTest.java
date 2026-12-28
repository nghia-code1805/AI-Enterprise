package vn.mep.platform.internal.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.document.ApprovalFlows;
import vn.mep.platform.internal.document.ApprovalOutcome;
import vn.mep.platform.internal.document.ApprovalStep;
import vn.mep.platform.internal.document.ApproverRoles;
import vn.mep.platform.internal.document.DocumentRef;
import vn.mep.platform.internal.iam.RoleRepository;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.SeparationLevel;

/**
 * Luồng duyệt cấu hình được cộng các cấp duyệt thêm của chứng từ ({@code extraApprovalLevels}, ADR 0036): tổng số cấp là số
 * cấp của luồng cộng cấp thêm, các cấp thêm kiểm vai trò của cấp cuối của luồng.
 */
class ConfiguredApprovalFlowResolverTest {

    private final ApprovalFlowRepository flows = mock(ApprovalFlowRepository.class);
    private final ApprovalFlowLevelRepository levels = mock(ApprovalFlowLevelRepository.class);
    private final ApproverRoles approverRoles = mock(ApproverRoles.class);
    private final ConfiguredApprovalFlowResolver resolver =
            new ConfiguredApprovalFlowResolver(flows, levels, mock(RoleRepository.class), approverRoles);

    private final UUID approver = UUID.randomUUID();
    private final UUID firstRole = UUID.randomUUID();
    private final UUID lastRole = UUID.randomUUID();

    private static DocumentRef ref(int approvedLevels, int extraLevels) {
        return ref(approvedLevels, extraLevels, "PAYMENT", false);
    }

    private static DocumentRef ref(int approvedLevels, int extraLevels, String flowType, boolean requiresFlow) {
        return new DocumentRef(
                UUID.randomUUID(),
                "PAYMENT",
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                LocalDate.parse("2026-05-10"),
                SeparationLevel.FULL,
                new BigDecimal("1000000"),
                approvedLevels,
                extraLevels,
                flowType,
                requiresFlow);
    }

    private void twoLevelFlow() {
        ApprovalFlow flow = flow("PAYMENT", "Luồng chi", 0, null, null);
        ApprovalFlowLevel one = level(flow, 1, firstRole);
        ApprovalFlowLevel two = level(flow, 2, lastRole);
        when(flows.findByDocTypeInAndActiveTrue(Set.of("PAYMENT"))).thenReturn(List.of(flow));
        when(levels.findByFlowIdIn(any())).thenReturn(List.of(two, one));
    }

    private static ApprovalFlow flow(
            String type, String name, int priority, @Nullable String min, @Nullable String max) {
        UUID id = UUID.randomUUID();
        ApprovalFlow flow = mock(ApprovalFlow.class);
        when(flow.requireId()).thenReturn(id);
        when(flow.getDocType()).thenReturn(type);
        when(flow.getName()).thenReturn(name);
        when(flow.getPriority()).thenReturn(priority);
        when(flow.getMinAmount()).thenReturn(min == null ? null : new BigDecimal(min));
        when(flow.getMaxAmount()).thenReturn(max == null ? null : new BigDecimal(max));
        return flow;
    }

    private static ApprovalFlowLevel level(ApprovalFlow flow, int levelNo, UUID role) {
        UUID flowId = flow.requireId();
        ApprovalFlowLevel level = mock(ApprovalFlowLevel.class);
        when(level.getFlowId()).thenReturn(flowId);
        when(level.getLevelNo()).thenReturn(levelNo);
        when(level.getRoleId()).thenReturn(role);
        return level;
    }

    /** Người duyệt chỉ giữ đúng các vai trò này. */
    private void approverHolds(UUID... roles) {
        Set<UUID> held = Set.of(roles);
        ApproverRoles.Held answer = mock(ApproverRoles.Held.class);
        when(answer.holds(any(), any())).thenAnswer(call -> held.contains(call.<UUID>getArgument(0)));
        when(approverRoles.heldBy(approver)).thenReturn(answer);
    }

    @Test
    void anExtraLevelAddsOneApprovalAfterTheLastLevelOfTheFlow() {
        twoLevelFlow();
        approverHolds(firstRole, lastRole);

        assertThat(resolver.onApprove(ref(0, 1), approver)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(ref(1, 1), approver)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(ref(2, 1), approver)).isEqualTo(ApprovalOutcome.APPROVED);
    }

    @Test
    void withoutExtraLevelsTheFlowEndsAtItsLastLevel() {
        twoLevelFlow();
        approverHolds(firstRole, lastRole);

        assertThat(resolver.onApprove(ref(1, 0), approver)).isEqualTo(ApprovalOutcome.APPROVED);
    }

    @Test
    void theExtraLevelNeedsTheRoleOfTheLastLevelOfTheFlow() {
        twoLevelFlow();
        approverHolds(firstRole);

        assertThatThrownBy(() -> resolver.onApprove(ref(2, 1), approver))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("cấp duyệt 2");
    }

    @Test
    void withoutAFlowTheExtraLevelNeedsNoRoleButStillCounts() {
        when(flows.findByDocTypeInAndActiveTrue(any())).thenReturn(List.of());

        assertThat(resolver.onApprove(ref(0, 1), approver)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(ref(1, 1), approver)).isEqualTo(ApprovalOutcome.APPROVED);
    }

    @Test
    void theFlowIsSelectedByTheApprovalFlowTypeNotTheDocumentType() {
        ApprovalFlow flow = flow("PAYMENT_EXCEPTION", "Đơn ngoại lệ", 0, null, null);
        ApprovalFlowLevel one = level(flow, 1, firstRole);
        ApprovalFlowLevel two = level(flow, 2, lastRole);
        when(flows.findByDocTypeInAndActiveTrue(Set.of("PAYMENT_EXCEPTION"))).thenReturn(List.of(flow));
        when(levels.findByFlowIdIn(any())).thenReturn(List.of(one, two));
        approverHolds(firstRole, lastRole);

        DocumentRef first = ref(0, 0, "PAYMENT_EXCEPTION", true);
        assertThat(resolver.onSubmit(first)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(first, approver)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(ref(1, 0, "PAYMENT_EXCEPTION", true), approver))
                .isEqualTo(ApprovalOutcome.APPROVED);
    }

    @Test
    void aDocumentRequiringAConfiguredFlowIsRefusedWhenNoFlowMatches() {
        when(flows.findByDocTypeInAndActiveTrue(any())).thenReturn(List.of());

        DocumentRef ref = ref(0, 0, "PAYMENT_EXCEPTION", true);
        assertThatThrownBy(() -> resolver.onSubmit(ref))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(DocumentErrorCode.APPROVAL_FLOW_MISSING));
        // Luồng bị ngừng dùng sau lúc trình: lần duyệt cũng bị từ chối, không rơi về một cấp.
        assertThatThrownBy(() -> resolver.onApprove(ref, approver))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(DocumentErrorCode.APPROVAL_FLOW_MISSING));
    }

    /** Khoảng {@code [min, max)}, rồi ưu tiên cao nhất, rồi cận dưới cao nhất. */
    @Test
    void theFlowIsPickedByRangeThenPriorityThenHighestFloor() {
        ApprovalFlow any = flow("PAYMENT", "mọi giá trị", 0, null, null);
        ApprovalFlow small = flow("PAYMENT", "dưới 1 triệu", 0, null, "1000000");
        ApprovalFlow big = flow("PAYMENT", "từ 1 triệu", 0, "1000000", "5000000");
        ApprovalFlow urgent = flow("PAYMENT", "ưu tiên", 5, "3000000", null);
        List<ApprovalFlow> all = List.of(any, small, big, urgent);
        List<ApprovalFlowLevel> allLevels =
                all.stream().map(flow -> level(flow, 1, firstRole)).toList();
        when(flows.findByDocTypeInAndActiveTrue(any())).thenReturn(all);
        when(levels.findByFlowIdIn(any())).thenReturn(allLevels);
        ApprovalFlows loaded = resolver.load(Set.of("PAYMENT"));

        assertThat(pickedFor(loaded, "1000000")).isEqualTo("từ 1 triệu");
        assertThat(pickedFor(loaded, "3000000")).isEqualTo("ưu tiên");
        assertThat(pickedFor(loaded, null)).isEqualTo("mọi giá trị");
        // Hai luồng cùng ưu tiên, cùng không có cận dưới: chọn theo id, nên chỉ cần ổn định.
        assertThat(pickedFor(loaded, "999999")).isIn("dưới 1 triệu", "mọi giá trị");
        assertThat(pickedFor(loaded, "999999")).isEqualTo(pickedFor(loaded, "999999"));
    }

    private static @Nullable String pickedFor(ApprovalFlows loaded, @Nullable String amount) {
        DocumentRef base = ref(0, 0);
        ApprovalStep.LevelRole role = loaded.step(new DocumentRef(
                        base.tenantId(),
                        base.documentType(),
                        base.documentId(),
                        base.createdBy(),
                        base.orgUnitId(),
                        base.docDate(),
                        base.separationLevel(),
                        amount == null ? null : new BigDecimal(amount),
                        0,
                        0,
                        base.approvalFlowType(),
                        false))
                .role();
        return role == null ? null : role.flowName();
    }
}
