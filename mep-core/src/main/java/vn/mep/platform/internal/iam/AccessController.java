package vn.mep.platform.internal.iam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.iam.AccessService.Assignment;
import vn.mep.platform.internal.iam.AccessService.DutyException;
import vn.mep.platform.internal.iam.AccessService.RoleDetail;
import vn.mep.platform.internal.iam.AccessService.RoleWithHolders;
import vn.mep.platform.internal.iam.AccessService.UserFilter;
import vn.mep.platform.internal.iam.AccessService.UserWithRoles;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Quản lý vai trò, người dùng và giao vai trò ({@code /api/roles}, {@code /api/permissions}, {@code /api/users},
 * {@code /api/user-roles}; ADR 0020). Controller chỉ chuyển lời gọi sang {@link AccessService} (quyền kiểm ở service) và
 * không nhận tenant từ request. Sửa và xóa cần {@code If-Match} là {@code ETag} của lần đọc trước (ADR 0014); {@code POST}
 * cần {@code Idempotency-Key}.
 */
@RestController
@Profile("api")
@RequestMapping("/api")
public class AccessController {

    private final AccessService service;

    AccessController(AccessService service) {
        this.service = service;
    }

    // ---------------------------------------------------------------- danh mục quyền

    /** Danh mục quyền theo mã, để màn giao quyền cho vai trò chọn. */
    @GetMapping("/permissions")
    public List<PermissionView> permissions() {
        return service.listPermissions().stream().map(AccessController::view).toList();
    }

    // ---------------------------------------------------------------- vai trò

    @GetMapping("/roles")
    public PageResult<RoleSummary> roles(
            @RequestParam(name = "q", required = false) @Nullable String q,
            @SortableBy(
                            value = {"name", "createdAt"},
                            defaultSort = "name,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.pageRoles(q, pageQuery.toPageable())).map(AccessController::summary);
    }

    @PostMapping("/roles")
    public ResponseEntity<RoleView> createRole(@Valid @RequestBody RoleRequest request) {
        RoleDetail created = service.createRole(request.name(), request.description(), codes(request.permissions()));
        return ResponseEntity.created(URI.create("/api/roles/" + created.role().requireId()))
                .eTag(ETags.of(created.role()))
                .body(view(created));
    }

    @GetMapping("/roles/{id}")
    public ResponseEntity<RoleView> role(@PathVariable UUID id) {
        RoleDetail detail = service.getRole(id);
        return ResponseEntity.ok().eTag(ETags.of(detail.role())).body(view(detail));
    }

    /** Thay tên, mô tả và tập quyền của vai trò; {@code exception} chỉ gửi khi xác nhận ngoại lệ tách nhiệm. */
    @PutMapping("/roles/{id}")
    public ResponseEntity<RoleView> updateRole(
            @PathVariable UUID id,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch,
            @Valid @RequestBody RoleUpdateRequest request) {
        RoleDetail updated = service.updateRole(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name(),
                request.description(),
                codes(request.permissions()),
                exception(request.exception()));
        return ResponseEntity.ok().eTag(ETags.of(updated.role())).body(view(updated));
    }

    @DeleteMapping("/roles/{id}")
    public ResponseEntity<Void> deleteRole(
            @PathVariable UUID id, @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch) {
        service.deleteRole(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- người dùng

    /** Danh sách người dùng kèm vai trò đang giữ; lọc theo tên, trạng thái, vai trò, hoặc chỉ người chưa có vai trò. */
    @GetMapping("/users")
    public PageResult<UserSummary> users(
            @RequestParam(name = "q", required = false) @Nullable String q,
            @RequestParam(name = "status", required = false) @Nullable AppUserStatus status,
            @RequestParam(name = "roleId", required = false) @Nullable UUID roleId,
            @RequestParam(name = "withoutRole", defaultValue = "false") boolean withoutRole,
            @SortableBy(
                            value = {"displayName", "createdAt"},
                            defaultSort = "displayName,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.pageUsers(new UserFilter(q, status, roleId, withoutRole), pageQuery.toPageable()))
                .map(AccessController::summary);
    }

    /** Đăng ký hồ sơ cho tài khoản Keycloak đã có ({@code userId} là claim {@code sub} của tài khoản). */
    @PostMapping("/users")
    public ResponseEntity<UserView> registerUser(@Valid @RequestBody RegisterUserRequest request) {
        AppUser user = service.registerUser(request.userId(), request.displayName());
        return ResponseEntity.created(URI.create("/api/users/" + user.requireId()))
                .eTag(ETags.of(user))
                .body(view(user));
    }

    @GetMapping("/users/{id}")
    public ResponseEntity<UserView> user(@PathVariable UUID id) {
        AppUser user = service.getUser(id);
        return ResponseEntity.ok().eTag(ETags.of(user)).body(view(user));
    }

    @PutMapping("/users/{id}")
    public ResponseEntity<UserView> updateUser(
            @PathVariable UUID id,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch,
            @Valid @RequestBody UpdateUserRequest request) {
        AppUser user = service.updateUser(id, ETags.parseIfMatch(ifMatch), request.displayName(), request.status());
        return ResponseEntity.ok().eTag(ETags.of(user)).body(view(user));
    }

    // ---------------------------------------------------------------- giao vai trò

    @GetMapping("/users/{id}/roles")
    public List<AssignmentView> assignments(@PathVariable UUID id) {
        return service.listAssignments(id).stream().map(AccessController::view).toList();
    }

    /**
     * Giao vai trò cho người dùng. Làm người đó giữ cả hai phía của một cặp tách nhiệm thì 422
     * {@code MEP-PLT-DUTY-CONFLICT} (kèm từng cặp ở {@code errors}); người có quyền xác nhận gửi lại kèm {@code exception}.
     */
    @PostMapping("/users/{id}/roles")
    public ResponseEntity<AssignmentView> assign(@PathVariable UUID id, @Valid @RequestBody AssignRequest request) {
        Assignment assigned = service.assign(id, request.roleId(), request.orgUnitId(), exception(request.exception()));
        return ResponseEntity.created(URI.create("/api/users/" + id + "/roles")).body(view(assigned));
    }

    @DeleteMapping("/user-roles/{id}")
    public ResponseEntity<Void> revoke(@PathVariable UUID id) {
        service.revokeAssignment(id);
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- ánh xạ

    private static Set<String> codes(@Nullable List<String> permissions) {
        return permissions == null ? Set.of() : Set.copyOf(permissions);
    }

    private static @Nullable DutyException exception(@Nullable ExceptionRequest request) {
        return request == null ? null : new DutyException(request.reason());
    }

    private static PermissionView view(Permission permission) {
        return new PermissionView(
                permission.getCode(),
                permission.getModule(),
                permission.getFeature(),
                permission.getAction(),
                permission.isSensitive(),
                permission.isRequiresMfa(),
                permission.isWholeTenant(),
                permission.getDescription());
    }

    private static RoleSummary summary(RoleWithHolders row) {
        Role role = row.role();
        return new RoleSummary(role.requireId(), role.getName(), role.getDescription(), row.holders(), version(role));
    }

    private static RoleView view(RoleDetail detail) {
        Role role = detail.role();
        return new RoleView(
                role.requireId(),
                role.getName(),
                role.getDescription(),
                detail.permissionCodes(),
                detail.holders(),
                detail.inApprovalFlow(),
                detail.dutyConflicts().stream()
                        .map(pair -> new DutyPairView(pair.code(), pair.title()))
                        .toList(),
                version(role));
    }

    private static UserSummary summary(UserWithRoles row) {
        AppUser user = row.user();
        List<Assignment> assignments = row.assignments();
        return new UserSummary(
                user.requireId(),
                user.getDisplayName(),
                user.getStatus(),
                assignments == null
                        ? null
                        : assignments.stream().map(AccessController::view).toList(),
                version(user));
    }

    private static UserView view(AppUser user) {
        return new UserView(user.requireId(), user.getDisplayName(), user.getStatus(), version(user));
    }

    private static AssignmentView view(Assignment assignment) {
        UserRole userRole = assignment.userRole();
        return new AssignmentView(
                userRole.requireId(),
                userRole.getUserId(),
                userRole.getRoleId(),
                assignment.roleName(),
                userRole.getOrgUnitId(),
                assignment.ineffectivePermissions(),
                userRole.getCreatedBy(),
                userRole.getCreatedAt());
    }

    private static long version(vn.mep.platform.kernel.BaseEntity entity) {
        return Objects.requireNonNull(entity.getVersion(), "version");
    }

    // ---------------------------------------------------------------- DTO

    /** Một quyền trong danh mục; {@code wholeTenant} là chỉ có hiệu lực khi vai trò được giao ở toàn doanh nghiệp. */
    public record PermissionView(
            String code,
            String module,
            String feature,
            String action,
            boolean sensitive,
            boolean requiresMfa,
            boolean wholeTenant,
            String description) {}

    /** Một cặp việc phải tách nhiệm (mục 10.3). */
    public record DutyPairView(String code, String title) {}

    /** Dòng của danh sách vai trò; {@code holders} là số người đang giữ. */
    public record RoleSummary(
            UUID id, String name, @Nullable String description, int holders, long version) {}

    /**
     * Vai trò kèm mã quyền (sắp theo chữ).
     *
     * @param holders số người đang giữ
     * @param inApprovalFlow đang là người duyệt của một cấp trong luồng duyệt, nên chưa xóa được
     * @param dutyConflicts các cặp tách nhiệm mà một mình vai trò này đã chạm cả hai phía
     */
    public record RoleView(
            UUID id,
            String name,
            @Nullable String description,
            List<String> permissions,
            int holders,
            boolean inApprovalFlow,
            List<DutyPairView> dutyConflicts,
            long version) {}

    /** Body tạo vai trò. */
    public record RoleRequest(
            @NotBlank @Size(max = 100) String name,
            @Nullable @Size(max = 2000) String description,
            @Nullable List<String> permissions) {}

    /** Body thay vai trò; {@code exception} chỉ có khi xác nhận ngoại lệ tách nhiệm. */
    public record RoleUpdateRequest(
            @NotBlank @Size(max = 100) String name,
            @Nullable @Size(max = 2000) String description,
            @Nullable List<String> permissions,
            @Nullable @Valid ExceptionRequest exception) {}

    /** Lý do xác nhận ngoại lệ tách nhiệm. */
    public record ExceptionRequest(
            @NotBlank @Size(max = 2000) String reason) {}

    /** Hồ sơ người dùng. */
    public record UserView(UUID id, String displayName, AppUserStatus status, long version) {}

    /** Người dùng trong danh sách; {@code roles} là {@code null} khi người xem không có quyền xem việc giao vai trò. */
    public record UserSummary(
            UUID id,
            String displayName,
            AppUserStatus status,
            @Nullable List<AssignmentView> roles,
            long version) {}

    /** Body đăng ký hồ sơ: {@code userId} là {@code sub} của tài khoản Keycloak. */
    public record RegisterUserRequest(
            @NotNull UUID userId, @NotBlank @Size(max = 200) String displayName) {}

    /** Body sửa hồ sơ. */
    public record UpdateUserRequest(
            @NotBlank @Size(max = 200) String displayName,
            @NotNull AppUserStatus status) {}

    /**
     * Một lần giao vai trò; {@code orgUnitId} {@code null} là toàn tenant. {@code ineffectivePermissions} là số quyền của vai trò không có
     * hiệu lực ở lần giao này, vì chỉ dùng được khi giao ở toàn doanh nghiệp (ADR 0074).
     */
    public record AssignmentView(
            UUID id,
            UUID userId,
            UUID roleId,
            String roleName,
            @Nullable UUID orgUnitId,
            int ineffectivePermissions,
            @Nullable UUID grantedBy,
            @Nullable Instant grantedAt) {}

    /** Body giao vai trò; {@code exception} chỉ có khi xác nhận ngoại lệ tách nhiệm. */
    public record AssignRequest(
            @NotNull UUID roleId,
            @Nullable UUID orgUnitId,
            @Nullable @Valid ExceptionRequest exception) {}
}
