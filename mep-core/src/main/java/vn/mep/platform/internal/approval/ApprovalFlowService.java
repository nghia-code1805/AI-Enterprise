package vn.mep.platform.internal.approval;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.iam.Role;
import vn.mep.platform.internal.iam.RoleRepository;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Quản lý luồng duyệt của tenant hiện tại (mục 10.4, ADR 0022). Quyền kiểm ở đây ({@code platform.approval-flow:*}); đọc là
 * quyền thường, tạo và sửa là quyền nhạy cảm. Luồng không bị xóa: ngưng dùng bằng {@code active = false} để giữ dấu vết.
 * Mọi thay đổi (luồng và từng cấp) vào nhật ký thay đổi qua {@code @AuditTrail}.
 */
@Service
public class ApprovalFlowService {

    /** Số cấp duyệt tối đa của một luồng. */
    public static final int MAX_LEVELS = 10;

    private final ApprovalFlowRepository flows;
    private final ApprovalFlowLevelRepository levels;
    private final RoleRepository roles;

    ApprovalFlowService(ApprovalFlowRepository flows, ApprovalFlowLevelRepository levels, RoleRepository roles) {
        this.flows = flows;
        this.levels = levels;
        this.roles = roles;
    }

    /** Luồng kèm vai trò của từng cấp theo thứ tự (phần tử đầu là cấp 1). */
    public record FlowDetail(ApprovalFlow flow, List<UUID> roleIds) {}

    @PreAuthorize("hasAuthority('platform.approval-flow:read')")
    @Transactional(readOnly = true)
    public Page<ApprovalFlow> page(@Nullable String docType, Pageable pageable) {
        return docType == null ? flows.findAll(pageable) : flows.findByDocType(docType, pageable);
    }

    /** Số cấp của từng luồng trong trang, để màn danh sách hiện mà không nạp từng luồng. */
    @PreAuthorize("hasAuthority('platform.approval-flow:read')")
    @Transactional(readOnly = true)
    public Map<UUID, Integer> levelCounts(List<UUID> flowIds) {
        Map<UUID, Integer> counts = new HashMap<>();
        for (ApprovalFlowLevel level : levels.findByFlowIdIn(flowIds)) {
            counts.merge(level.getFlowId(), 1, Integer::sum);
        }
        return counts;
    }

    @PreAuthorize("hasAuthority('platform.approval-flow:read')")
    @Transactional(readOnly = true)
    public FlowDetail get(UUID id) {
        ApprovalFlow flow = flows.findById(id).orElseThrow(() -> notFound(id));
        return new FlowDetail(flow, roleIdsOf(id));
    }

    /**
     * Tạo luồng. {@code roleIds} là vai trò của từng cấp theo thứ tự (phần tử đầu là cấp 1).
     *
     * @throws BusinessException {@code VALIDATION} khi dữ liệu sai; {@code FLOW_NAME_TAKEN}; {@code FLOW_ROLE_UNKNOWN}
     */
    @PreAuthorize("hasAuthority('platform.approval-flow:create')")
    @Transactional
    public FlowDetail create(
            String docType,
            String name,
            @Nullable BigDecimal minAmount,
            @Nullable BigDecimal maxAmount,
            int priority,
            boolean active,
            List<UUID> roleIds) {
        validate(docType, name, minAmount, maxAmount, priority, roleIds);
        requireKnownRoles(roleIds);
        if (flows.existsByDocTypeAndName(docType, name)) {
            throw nameTaken(name);
        }
        ApprovalFlow flow = flows.saveAndFlush(new ApprovalFlow(docType, name, minAmount, maxAmount, priority, active));
        UUID flowId = flow.requireId();
        List<ApprovalFlowLevel> created = new ArrayList<>();
        for (int i = 0; i < roleIds.size(); i++) {
            created.add(new ApprovalFlowLevel(flowId, i + 1, roleIds.get(i)));
        }
        levels.saveAllAndFlush(created);
        return new FlowDetail(flow, List.copyOf(roleIds));
    }

    /**
     * Thay tên, khoảng giá trị, độ ưu tiên, trạng thái và danh sách cấp của luồng (loại chứng từ không đổi). Nạp luồng bằng khóa
     * tăng phiên bản vì đổi cấp chỉ đổi các dòng {@code approval_flow_level}, không đổi dòng luồng: không tăng thì {@code ETag}
     * đứng yên và hai người sửa cấp ghi đè nhau mà không có 409.
     */
    @PreAuthorize("hasAuthority('platform.approval-flow:update')")
    @Transactional
    public FlowDetail update(
            UUID id,
            long expectedVersion,
            String name,
            @Nullable BigDecimal minAmount,
            @Nullable BigDecimal maxAmount,
            int priority,
            boolean active,
            List<UUID> roleIds) {
        ApprovalFlow flow = flows.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(flow, expectedVersion);
        validate(flow.getDocType(), name, minAmount, maxAmount, priority, roleIds);
        requireKnownRoles(roleIds);
        flows.findByDocTypeAndName(flow.getDocType(), name)
                .filter(other -> !other.requireId().equals(id))
                .ifPresent(other -> {
                    throw nameTaken(name);
                });
        flow.update(name, minAmount, maxAmount, priority, active);
        List<ApprovalFlowLevel> current = levels.findByFlowIdOrderByLevelNo(id);
        for (int i = 0; i < roleIds.size(); i++) {
            if (i < current.size()) {
                if (!current.get(i).getRoleId().equals(roleIds.get(i))) {
                    current.get(i).changeRole(roleIds.get(i));
                }
            } else {
                levels.save(new ApprovalFlowLevel(id, i + 1, roleIds.get(i)));
            }
        }
        if (current.size() > roleIds.size()) {
            levels.deleteAll(current.subList(roleIds.size(), current.size()));
        }
        levels.flush();
        return new FlowDetail(flows.saveAndFlush(flow), List.copyOf(roleIds));
    }

    private List<UUID> roleIdsOf(UUID flowId) {
        return levels.findByFlowIdOrderByLevelNo(flowId).stream()
                .map(ApprovalFlowLevel::getRoleId)
                .toList();
    }

    private void requireKnownRoles(List<UUID> roleIds) {
        Set<UUID> wanted = new HashSet<>(roleIds);
        Set<UUID> found = new HashSet<>();
        for (Role role : roles.findByIdIn(wanted)) {
            found.add(role.requireId());
        }
        wanted.removeAll(found);
        if (!wanted.isEmpty()) {
            throw new BusinessException(
                    ApprovalErrorCode.FLOW_ROLE_UNKNOWN,
                    "Có vai trò của cấp duyệt không có trong doanh nghiệp: " + wanted + ".");
        }
    }

    private static void validate(
            String docType,
            String name,
            @Nullable BigDecimal minAmount,
            @Nullable BigDecimal maxAmount,
            int priority,
            List<UUID> roleIds) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!DocumentEntity.DOCUMENT_TYPE_FORMAT.matcher(docType).matches()) {
            violations.add(new FieldViolation(
                    "docType", "Mã loại chứng từ gồm chữ hoa, số, gạch dưới, 2 đến 30 ký tự, bắt đầu bằng chữ."));
        }
        if (name.isBlank() || name.length() > 100) {
            violations.add(new FieldViolation("name", "Tên luồng dài từ 1 đến 100 ký tự."));
        }
        checkAmount("minAmount", minAmount, true, violations);
        checkAmount("maxAmount", maxAmount, false, violations);
        if (minAmount != null && maxAmount != null && minAmount.compareTo(maxAmount) >= 0) {
            violations.add(new FieldViolation("maxAmount", "Cận trên phải lớn hơn cận dưới."));
        }
        if (priority < 0) {
            violations.add(new FieldViolation("priority", "Độ ưu tiên không âm."));
        }
        if (roleIds.isEmpty() || roleIds.size() > MAX_LEVELS) {
            violations.add(new FieldViolation("levels", "Luồng có từ 1 đến " + MAX_LEVELS + " cấp duyệt."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Luồng duyệt không hợp lệ.", violations);
        }
    }

    private static void checkAmount(
            String field, @Nullable BigDecimal value, boolean allowZero, List<FieldViolation> violations) {
        if (value == null) {
            return;
        }
        if (value.stripTrailingZeros().scale() > 0) {
            violations.add(new FieldViolation(field, "Số tiền là VND, không có phần thập phân."));
        } else if (allowZero ? value.signum() < 0 : value.signum() <= 0) {
            violations.add(new FieldViolation(field, allowZero ? "Không âm." : "Lớn hơn 0."));
        }
    }

    private static BusinessException nameTaken(String name) {
        return new BusinessException(
                ApprovalErrorCode.FLOW_NAME_TAKEN, "Đã có luồng duyệt \"" + name + "\" cho loại chứng từ này.");
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy luồng duyệt " + id);
    }
}
