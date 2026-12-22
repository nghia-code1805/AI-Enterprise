package vn.mep.platform.internal.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.internal.document.ApprovalOutcome;
import vn.mep.platform.internal.document.DocumentRef;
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
    private final JdbcClient jdbc = mock(JdbcClient.class);
    private final ConfiguredApprovalFlowResolver resolver = new ConfiguredApprovalFlowResolver(flows, levels, jdbc);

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
        ApprovalFlow flow = mock(ApprovalFlow.class);
        when(flow.requireId()).thenReturn(UUID.randomUUID());
        when(flow.getName()).thenReturn("Luồng chi");
        when(flows.matching(eq("PAYMENT"), any())).thenReturn(List.of(flow));
        ApprovalFlowLevel one = mock(ApprovalFlowLevel.class);
        when(one.getRoleId()).thenReturn(firstRole);
        ApprovalFlowLevel two = mock(ApprovalFlowLevel.class);
        when(two.getRoleId()).thenReturn(lastRole);
        when(levels.findByFlowIdOrderByLevelNo(any())).thenReturn(List.of(one, two));
    }

    /**
     * Người duyệt chỉ giữ đúng các vai trò này: truy vấn đếm vai trò của {@code holdsRole} trả 1 cho vai trò được giữ, 0 cho
     * vai trò khác. Chuỗi {@code JdbcClient} dựng tay vì mô phỏng sâu không khớp được tham số theo giá trị.
     */
    private void approverHolds(UUID... roles) {
        java.util.Set<UUID> held = java.util.Set.of(roles);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        java.util.concurrent.atomic.AtomicReference<Object> role = new java.util.concurrent.atomic.AtomicReference<>();
        when(jdbc.sql(any(String.class))).thenReturn(spec);
        when(spec.param(any(String.class), any())).thenAnswer(call -> {
            if ("role".equals(call.getArgument(0))) {
                role.set(call.getArgument(1));
            }
            return spec;
        });
        @SuppressWarnings("unchecked")
        JdbcClient.MappedQuerySpec<Long> query = mock(JdbcClient.MappedQuerySpec.class);
        when(spec.query(Long.class)).thenReturn(query);
        when(query.single()).thenAnswer(call -> held.contains(role.get()) ? 1L : 0L);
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
        when(flows.matching(eq("PAYMENT"), any())).thenReturn(List.of());

        assertThat(resolver.onApprove(ref(0, 1), approver)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(ref(1, 1), approver)).isEqualTo(ApprovalOutcome.APPROVED);
    }

    @Test
    void theFlowIsSelectedByTheApprovalFlowTypeNotTheDocumentType() {
        ApprovalFlow flow = mock(ApprovalFlow.class);
        when(flow.requireId()).thenReturn(UUID.randomUUID());
        when(flow.getName()).thenReturn("Đơn ngoại lệ");
        when(flows.matching(eq("PAYMENT_EXCEPTION"), any())).thenReturn(List.of(flow));
        ApprovalFlowLevel one = mock(ApprovalFlowLevel.class);
        when(one.getRoleId()).thenReturn(firstRole);
        ApprovalFlowLevel two = mock(ApprovalFlowLevel.class);
        when(two.getRoleId()).thenReturn(lastRole);
        when(levels.findByFlowIdOrderByLevelNo(any())).thenReturn(List.of(one, two));
        approverHolds(firstRole, lastRole);

        DocumentRef first = ref(0, 0, "PAYMENT_EXCEPTION", true);
        assertThat(resolver.onSubmit(first)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(first, approver)).isEqualTo(ApprovalOutcome.PENDING);
        assertThat(resolver.onApprove(ref(1, 0, "PAYMENT_EXCEPTION", true), approver))
                .isEqualTo(ApprovalOutcome.APPROVED);
    }

    @Test
    void aDocumentRequiringAConfiguredFlowIsRefusedWhenNoFlowMatches() {
        when(flows.matching(eq("PAYMENT_EXCEPTION"), any())).thenReturn(List.of());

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
}
