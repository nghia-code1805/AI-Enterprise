package vn.mep.platform.internal.approval;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.internal.document.ApprovalFlowTypes.ApprovalFlowType;

/**
 * Soát cấu hình luồng duyệt của một loại chứng từ và chỉ ra chỗ làm chứng từ bị kẹt hoặc được duyệt lỏng hơn ý người cấu hình. Chỉ
 * cảnh báo: sửa nhiều luồng thì có lúc giữa chừng chưa đủ. Thuần Java; luật chọn luồng lấy từ {@link FlowSelection}.
 */
public final class FlowCoverage {

    /** Loại cảnh báo. */
    public enum FlowProblem {

        /** Loại bắt buộc có luồng mà không có luồng nào đang dùng: không trình được. */
        FLOW_REQUIRED,

        /** Có khoảng giá trị không luồng nào khớp. */
        AMOUNT_GAP,

        /** Luồng đang dùng nhưng không chứng từ nào chọn tới nó. */
        FLOW_NEVER_USED,

        /** Vai trò của một cấp không có quyền duyệt loại chứng từ này. */
        ROLE_CANNOT_APPROVE,

        /** Không người nào đang hoạt động giữ vai trò của một cấp. */
        ROLE_WITHOUT_HOLDER
    }

    /**
     * Một cảnh báo.
     *
     * @param from đầu khoảng giá trị bị hở, tính cả giá trị này; null khi loại không có giá trị
     * @param to cuối khoảng bị hở, không tính giá trị này; null là không có cận trên
     */
    public record Finding(
            FlowProblem problem,
            @Nullable UUID flowId,
            @Nullable Integer levelNo,
            @Nullable UUID roleId,
            @Nullable BigDecimal from,
            @Nullable BigDecimal to) {}

    /** Một luồng đang dùng và vai trò của từng cấp theo thứ tự. */
    record ActiveFlow(ApprovalFlow flow, List<UUID> roleIds) {}

    /**
     * Những gì cần biết về các vai trò.
     *
     * @param permissions mã quyền của từng vai trò
     * @param held các vai trò có ít nhất một người đang hoạt động giữ
     */
    record Roles(Map<UUID, Set<String>> permissions, Set<UUID> held) {}

    private FlowCoverage() {}

    static List<Finding> check(ApprovalFlowType type, List<ActiveFlow> active, Roles roles) {
        List<Finding> findings = new ArrayList<>();
        if (active.isEmpty()) {
            if (type.required()) {
                findings.add(new Finding(FlowProblem.FLOW_REQUIRED, null, null, null, null, null));
            }
            return findings;
        }
        Set<UUID> used = type.hasAmount() ? walkAmounts(active, findings) : withoutAmount(active, findings);
        for (ActiveFlow each : active) {
            UUID flowId = each.flow().requireId();
            if (!used.contains(flowId)) {
                findings.add(new Finding(FlowProblem.FLOW_NEVER_USED, flowId, null, null, null, null));
                continue;
            }
            for (int level = 1; level <= each.roleIds().size(); level++) {
                UUID roleId = each.roleIds().get(level - 1);
                if (!roles.permissions().getOrDefault(roleId, Set.of()).contains(type.approvePermission())) {
                    findings.add(new Finding(FlowProblem.ROLE_CANNOT_APPROVE, flowId, level, roleId, null, null));
                } else if (!roles.held().contains(roleId)) {
                    findings.add(new Finding(FlowProblem.ROLE_WITHOUT_HOLDER, flowId, level, roleId, null, null));
                }
            }
        }
        return findings;
    }

    /** Giữa hai mốc liền nhau (0 và mọi cận của các luồng) luồng được chọn không đổi, nên chỉ cần thử ở đầu mỗi đoạn. */
    private static Set<UUID> walkAmounts(List<ActiveFlow> active, List<Finding> findings) {
        List<ApprovalFlow> flows = active.stream().map(ActiveFlow::flow).toList();
        TreeSet<BigDecimal> marks = new TreeSet<>(Set.of(BigDecimal.ZERO));
        for (ApprovalFlow flow : flows) {
            Optional.ofNullable(flow.getMinAmount()).ifPresent(marks::add);
            Optional.ofNullable(flow.getMaxAmount()).ifPresent(marks::add);
        }
        Set<UUID> used = new HashSet<>();
        BigDecimal gapFrom = null;
        for (BigDecimal mark : marks) {
            Optional<ApprovalFlow> selected = FlowSelection.select(flows, mark);
            if (selected.isPresent()) {
                used.add(selected.get().requireId());
                if (gapFrom != null) {
                    findings.add(gap(gapFrom, mark));
                    gapFrom = null;
                }
            } else if (gapFrom == null) {
                gapFrom = mark;
            }
        }
        if (gapFrom != null) {
            findings.add(gap(gapFrom, null));
        }
        return used;
    }

    private static Set<UUID> withoutAmount(List<ActiveFlow> active, List<Finding> findings) {
        Optional<ApprovalFlow> selected =
                FlowSelection.select(active.stream().map(ActiveFlow::flow).toList(), null);
        if (selected.isEmpty()) {
            findings.add(gap(null, null));
            return Set.of();
        }
        return Set.of(selected.get().requireId());
    }

    private static Finding gap(@Nullable BigDecimal from, @Nullable BigDecimal to) {
        return new Finding(FlowProblem.AMOUNT_GAP, null, null, null, from, to);
    }
}
