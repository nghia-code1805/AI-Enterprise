package vn.mep.platform.internal.iam;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.TenantContext;

/**
 * Quản lý vai trò, người dùng và giao vai trò của một tenant (mục 10.1–10.3, ADR 0020). Quyền kiểm ở đây bằng
 * {@code @PreAuthorize}, không ở controller; mọi phương thức chạy trong transaction nên {@code app.tenant_id} được đặt từ
 * {@code TenantContext}. Thực thể gắn {@code @AuditTrail} nên mỗi thay đổi để lại dòng nhật ký.
 * <p>
 * <b>Tách nhiệm (mục 10.3).</b> Giao vai trò, hoặc đổi quyền của một vai trò đang có người giữ, mà làm một người giữ cả hai
 * phía của một {@link DutyPairs cặp việc} thì bị từ chối {@code MEP-PLT-DUTY-CONFLICT}, trừ khi người xác nhận (giữ quyền
 * {@value #APPROVE_EXCEPTION}) gửi kèm {@link DutyException lý do}: lúc đó thay đổi được thực hiện và ngoại lệ ghi vào
 * {@code plt.duty_exception} cho kiểm toán. Phạm vi đơn vị không được xét (xung đột theo quyền, thận trọng hơn).
 * <p>
 * <b>Phạm vi đơn vị.</b> {@code orgUnitId} của lần giao phải là đơn vị đang dùng của tenant: kiểm qua {@link OrgUnitDirectory}
 * ({@code masterdata} cài đặt, ADR 0028; {@code platform} không phụ thuộc {@code masterdata}).
 */
@Service
public class AccessService {

    /** Quyền xác nhận ngoại lệ tách nhiệm. */
    static final String APPROVE_EXCEPTION = "platform.user-role:approve";

    private final AppUserRepository users;
    private final RoleRepository roles;
    private final RolePermissionRepository rolePermissions;
    private final UserRoleRepository userRoles;
    private final PermissionRepository permissions;
    private final DutyConflicts duty;
    private final JdbcClient jdbc;
    private final OrgUnitDirectory orgUnits;

    AccessService(
            AppUserRepository users,
            RoleRepository roles,
            RolePermissionRepository rolePermissions,
            UserRoleRepository userRoles,
            PermissionRepository permissions,
            DutyConflicts duty,
            JdbcClient jdbc,
            OrgUnitDirectory orgUnits) {
        this.users = users;
        this.roles = roles;
        this.rolePermissions = rolePermissions;
        this.userRoles = userRoles;
        this.permissions = permissions;
        this.duty = duty;
        this.jdbc = jdbc;
        this.orgUnits = orgUnits;
    }

    /** Lý do xác nhận ngoại lệ tách nhiệm; có mặt nghĩa là người gửi đang xác nhận ngoại lệ. */
    public record DutyException(String reason) {}

    /** Vai trò kèm mã quyền (đã sắp theo thứ tự chữ). */
    public record RoleDetail(Role role, List<String> permissionCodes) {}

    /** Một lần giao vai trò kèm tên vai trò. */
    public record Assignment(UserRole userRole, String roleName) {}

    // ---------------------------------------------------------------- danh mục quyền

    /** Toàn bộ danh mục quyền, theo mã. */
    @PreAuthorize("hasAuthority('platform.role:read')")
    @Transactional(readOnly = true)
    public List<Permission> listPermissions() {
        return permissions.findAllByOrderByCodeAsc();
    }

    // ---------------------------------------------------------------- vai trò

    @PreAuthorize("hasAuthority('platform.role:read')")
    @Transactional(readOnly = true)
    public Page<Role> pageRoles(Pageable pageable) {
        return roles.findAll(pageable);
    }

    @PreAuthorize("hasAuthority('platform.role:read')")
    @Transactional(readOnly = true)
    public RoleDetail getRole(UUID id) {
        Role role = roles.findById(id).orElseThrow(() -> notFound("vai trò", id));
        return new RoleDetail(role, codesOfRole(id));
    }

    /** Tạo vai trò kèm tập quyền; vai trò mới chưa có ai giữ nên không có xung đột tách nhiệm. */
    @PreAuthorize("hasAuthority('platform.role:create')")
    @Transactional
    public RoleDetail createRole(String name, @Nullable String description, Set<String> permissionCodes) {
        if (roles.existsByName(name)) {
            throw roleNameTaken(name);
        }
        List<Permission> wanted = resolve(permissionCodes);
        Role role = roles.saveAndFlush(new Role(name, description));
        for (Permission permission : wanted) {
            rolePermissions.save(new RolePermission(role.requireId(), permission.getId()));
        }
        rolePermissions.flush();
        return new RoleDetail(role, sortedCodes(wanted));
    }

    /**
     * Đổi tên, mô tả và tập quyền của vai trò nếu nó vẫn ở phiên bản {@code expectedVersion} (ADR 0014); tập quyền được
     * thay nguyên. Có người đang giữ vai trò mà tập quyền mới làm họ vi phạm một cặp tách nhiệm thì cần {@code exception}.
     */
    @PreAuthorize("hasAnyAuthority('platform.role:update', '" + APPROVE_EXCEPTION + "')")
    @Transactional
    public RoleDetail updateRole(
            UUID id,
            long expectedVersion,
            String name,
            @Nullable String description,
            Set<String> permissionCodes,
            @Nullable DutyException exception) {
        requireAuthority(exception == null ? "platform.role:update" : APPROVE_EXCEPTION, exception);
        Role role = roles.findForUpdate(id).orElseThrow(() -> notFound("vai trò", id));
        ETags.requireVersion(role, expectedVersion);
        if (!role.getName().equals(name) && roles.existsByName(name)) {
            throw roleNameTaken(name);
        }
        List<Permission> wanted = resolve(permissionCodes);
        Set<String> wantedCodes = new HashSet<>(sortedCodes(wanted));

        Map<UUID, List<DutyPair>> conflicts = new HashMap<>();
        for (UUID holder : duty.holdersOf(id)) {
            Set<String> combined = duty.effectiveCodesWithout(holder, id);
            combined.addAll(wantedCodes);
            List<DutyPair> unexcused = duty.unexcused(holder, combined);
            if (!unexcused.isEmpty()) {
                conflicts.put(holder, unexcused);
            }
        }
        if (!conflicts.isEmpty() && exception == null) {
            throw dutyConflict(conflicts);
        }

        role.update(name, description);
        syncPermissions(role, wanted);
        Role saved = roles.saveAndFlush(role);
        if (!conflicts.isEmpty() && exception != null) {
            UUID tenantId = TenantContext.requireTenantId();
            UUID approver = CurrentUser.require().userId();
            conflicts.forEach((holder, pairs) ->
                    duty.record(tenantId, holder, duty.anyAssignment(holder, id), pairs, exception.reason(), approver));
        }
        return new RoleDetail(saved, sortedCodes(wanted));
    }

    /** Xóa vai trò chưa giao cho ai nếu nó vẫn ở phiên bản {@code expectedVersion}. */
    @PreAuthorize("hasAuthority('platform.role:cancel')")
    @Transactional
    public void deleteRole(UUID id, long expectedVersion) {
        Role role = roles.findById(id).orElseThrow(() -> notFound("vai trò", id));
        ETags.requireVersion(role, expectedVersion);
        if (userRoles.existsByRoleId(id)) {
            throw new BusinessException(
                    AccessErrorCode.ROLE_IN_USE, "Vai trò \"" + role.getName() + "\" đang được giao cho người dùng");
        }
        Long flowLevels = jdbc.sql("select count(*) from plt.approval_flow_level where role_id = :role")
                .param("role", id)
                .query(Long.class)
                .single();
        if (flowLevels > 0) {
            throw new BusinessException(
                    AccessErrorCode.ROLE_IN_USE,
                    "Vai trò \"" + role.getName() + "\" đang là người duyệt của một cấp trong luồng duyệt");
        }
        rolePermissions.deleteAll(rolePermissions.findByRoleId(id));
        rolePermissions.flush();
        roles.delete(role);
        roles.flush();
    }

    // ---------------------------------------------------------------- người dùng

    @PreAuthorize("hasAuthority('platform.user:read')")
    @Transactional(readOnly = true)
    public Page<AppUser> pageUsers(Pageable pageable) {
        return users.findAll(pageable);
    }

    @PreAuthorize("hasAuthority('platform.user:read')")
    @Transactional(readOnly = true)
    public AppUser getUser(UUID id) {
        return users.findById(id).orElseThrow(() -> notFound("người dùng", id));
    }

    /**
     * Đăng ký hồ sơ ở lõi cho một tài khoản Keycloak đã có: {@code subject} là claim {@code sub} của tài khoản, do người
     * tạo tài khoản cung cấp. Lõi không tạo tài khoản Keycloak (cách tạo là điểm chưa chốt); hồ sơ chưa có vai trò nào thì
     * người đó chưa có quyền nào.
     */
    @PreAuthorize("hasAuthority('platform.user:create')")
    @Transactional
    public AppUser registerUser(UUID subject, String displayName) {
        if (users.existsById(subject)) {
            throw new BusinessException(
                    AccessErrorCode.USER_ALREADY_REGISTERED,
                    "Tài khoản " + subject + " đã có hồ sơ ở doanh nghiệp này");
        }
        return users.saveAndFlush(new AppUser(subject, displayName));
    }

    /** Đổi tên hiển thị và trạng thái nếu hồ sơ vẫn ở phiên bản {@code expectedVersion}; không tự vô hiệu hóa chính mình. */
    @PreAuthorize("hasAuthority('platform.user:update')")
    @Transactional
    public AppUser updateUser(UUID id, long expectedVersion, String displayName, AppUserStatus status) {
        AppUser user = users.findById(id).orElseThrow(() -> notFound("người dùng", id));
        ETags.requireVersion(user, expectedVersion);
        if (status == AppUserStatus.DISABLED && id.equals(CurrentUser.require().userId())) {
            throw new BusinessException(
                    AccessErrorCode.SELF_DISABLE, "Bạn không thể vô hiệu hóa chính tài khoản của mình");
        }
        user.rename(displayName);
        user.changeStatus(status);
        return users.saveAndFlush(user);
    }

    // ---------------------------------------------------------------- giao vai trò

    @PreAuthorize("hasAuthority('platform.user-role:read')")
    @Transactional(readOnly = true)
    public List<Assignment> listAssignments(UUID userId) {
        if (!users.existsById(userId)) {
            throw notFound("người dùng", userId);
        }
        List<UserRole> assigned = userRoles.findByUserId(userId);
        Map<UUID, String> names = new HashMap<>();
        roles.findByIdIn(assigned.stream().map(UserRole::getRoleId).toList())
                .forEach(role -> names.put(role.requireId(), role.getName()));
        return assigned.stream()
                .map(a -> new Assignment(a, names.getOrDefault(a.getRoleId(), "")))
                .toList();
    }

    /**
     * Giao vai trò cho người dùng ở phạm vi {@code orgUnitId} ({@code null} là toàn tenant). Làm người đó giữ cả hai phía của
     * một cặp tách nhiệm thì bị từ chối, trừ khi người gọi xác nhận ngoại lệ bằng {@code exception}.
     */
    @PreAuthorize("hasAnyAuthority('platform.user-role:create', '" + APPROVE_EXCEPTION + "')")
    @Transactional
    public UserRole assignRole(UUID userId, UUID roleId, @Nullable UUID orgUnitId, @Nullable DutyException exception) {
        requireAuthority(exception == null ? "platform.user-role:create" : APPROVE_EXCEPTION, exception);
        if (!users.existsById(userId)) {
            throw notFound("người dùng", userId);
        }
        Role role = roles.findById(roleId).orElseThrow(() -> notFound("vai trò", roleId));
        if (orgUnitId != null && !orgUnits.existsActive(orgUnitId)) {
            throw new BusinessException(
                    AccessErrorCode.ORG_UNIT_NOT_FOUND,
                    "Đơn vị tổ chức của phạm vi không có trong doanh nghiệp hoặc đã ngừng dùng");
        }
        boolean duplicate = userRoles.findByUserId(userId).stream()
                .anyMatch(a -> a.getRoleId().equals(roleId) && Objects.equals(a.getOrgUnitId(), orgUnitId));
        if (duplicate) {
            throw new BusinessException(
                    AccessErrorCode.ROLE_ALREADY_ASSIGNED,
                    "Người dùng đã được giao vai trò \"" + role.getName() + "\" ở phạm vi này");
        }
        Set<String> combined = duty.effectiveCodes(userId);
        combined.addAll(duty.codesOfRole(roleId));
        List<DutyPair> conflicts = duty.unexcused(userId, combined);
        if (!conflicts.isEmpty() && exception == null) {
            throw dutyConflict(Map.of(userId, conflicts));
        }
        UserRole saved = userRoles.saveAndFlush(new UserRole(userId, roleId, orgUnitId));
        if (!conflicts.isEmpty() && exception != null) {
            duty.record(
                    TenantContext.requireTenantId(),
                    userId,
                    saved.requireId(),
                    conflicts,
                    exception.reason(),
                    CurrentUser.require().userId());
        }
        return saved;
    }

    /** Thu hồi một lần giao vai trò. */
    @PreAuthorize("hasAuthority('platform.user-role:cancel')")
    @Transactional
    public void revokeAssignment(UUID userRoleId) {
        UserRole assignment =
                userRoles.findById(userRoleId).orElseThrow(() -> notFound("lần giao vai trò", userRoleId));
        userRoles.delete(assignment);
        userRoles.flush();
    }

    // ---------------------------------------------------------------- nội bộ

    /** Chỉ người giữ {@code authority} mới đi tiếp; kèm ngoại lệ thì lý do không được rỗng. */
    private static void requireAuthority(String authority, @Nullable DutyException exception) {
        if (!CurrentUser.require().hasPermission(authority)) {
            throw new BusinessException(
                    exception == null ? CommonErrorCode.FORBIDDEN : AccessErrorCode.DUTY_EXCEPTION_FORBIDDEN,
                    exception == null
                            ? "Bạn không có quyền " + authority
                            : "Chỉ người có quyền " + authority + " mới xác nhận được ngoại lệ tách nhiệm");
        }
        if (exception != null && exception.reason().isBlank()) {
            throw new BusinessException(
                    AccessErrorCode.DUTY_EXCEPTION_FORBIDDEN,
                    "Xác nhận ngoại lệ tách nhiệm phải có lý do",
                    List.of(new FieldViolation("exception.reason", "Phải ghi lý do")));
        }
    }

    private List<String> codesOfRole(UUID roleId) {
        List<UUID> ids = rolePermissions.findByRoleId(roleId).stream()
                .map(RolePermission::getPermissionId)
                .toList();
        return sortedCodes(permissions.findByIdIn(ids));
    }

    /** Tra các mã quyền trong danh mục; mã lạ là lỗi, kèm danh sách từng mã. */
    private List<Permission> resolve(Set<String> codes) {
        List<Permission> found = codes.isEmpty() ? List.of() : permissions.findByCodeIn(codes);
        Set<String> foundCodes = new HashSet<>();
        found.forEach(p -> foundCodes.add(p.getCode()));
        List<FieldViolation> unknown = new ArrayList<>();
        for (String code : new TreeSet<>(codes)) {
            if (!foundCodes.contains(code)) {
                unknown.add(new FieldViolation("permissions", "Mã quyền không có trong danh mục: " + code));
            }
        }
        if (!unknown.isEmpty()) {
            throw new BusinessException(
                    AccessErrorCode.UNKNOWN_PERMISSION,
                    "Có " + unknown.size() + " mã quyền không có trong danh mục",
                    unknown);
        }
        return found;
    }

    /** Thay tập quyền của vai trò: bỏ dòng thừa, thêm dòng thiếu (mỗi thay đổi một dòng nhật ký). */
    private void syncPermissions(Role role, List<Permission> wanted) {
        UUID roleId = role.requireId();
        Set<UUID> wantedIds = new HashSet<>();
        wanted.forEach(p -> wantedIds.add(p.getId()));
        List<RolePermission> current = rolePermissions.findByRoleId(roleId);
        Set<UUID> currentIds = new HashSet<>();
        current.forEach(rp -> currentIds.add(rp.getPermissionId()));
        rolePermissions.deleteAll(current.stream()
                .filter(rp -> !wantedIds.contains(rp.getPermissionId()))
                .toList());
        for (Permission permission : wanted) {
            if (!currentIds.contains(permission.getId())) {
                rolePermissions.save(new RolePermission(roleId, permission.getId()));
            }
        }
        rolePermissions.flush();
    }

    private static List<String> sortedCodes(List<Permission> list) {
        return list.stream().map(Permission::getCode).sorted().toList();
    }

    private BusinessException dutyConflict(Map<UUID, List<DutyPair>> conflicts) {
        List<FieldViolation> violations = new ArrayList<>();
        conflicts.forEach((holder, pairs) -> {
            String who = users.findById(holder).map(AppUser::getDisplayName).orElse(holder.toString());
            for (DutyPair pair : pairs) {
                violations.add(new FieldViolation(pair.code(), who + ": " + pair.title()));
            }
        });
        return new BusinessException(
                AccessErrorCode.DUTY_CONFLICT,
                "Thay đổi này làm " + conflicts.size()
                        + " người giữ cả hai phía của cặp việc cần tách nhiệm; cần người có quyền " + APPROVE_EXCEPTION
                        + " xác nhận ngoại lệ kèm lý do",
                violations);
    }

    private static BusinessException roleNameTaken(String name) {
        return new BusinessException(AccessErrorCode.ROLE_NAME_TAKEN, "Tên vai trò \"" + name + "\" đã được dùng");
    }

    private static BusinessException notFound(String what, UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id);
    }
}
