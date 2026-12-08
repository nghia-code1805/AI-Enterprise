package vn.mep.platform.internal.iam;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.iam.DefaultRoleTemplates.Template;

/**
 * Tạo các vai trò mẫu ({@link DefaultRoleTemplates}) cho tenant hiện tại. Việc tạo tenant mới (sổ tenant {@code plt.tenant},
 * việc khác của GĐ 0) gọi hàm này trong transaction của tenant mới. Chạy lại không tạo trùng: vai trò đã có tên đó được giữ
 * nguyên, kể cả khi doanh nghiệp đã sửa tập quyền. Mã quyền của mẫu mà danh mục chưa có (chức năng chưa làm) bị bỏ qua.
 * <p>
 * Không gắn {@code @PreAuthorize}: do hệ thống gọi lúc khởi tạo tenant (chưa có người dùng nào để kiểm quyền), không phải do
 * một request của người dùng; không có endpoint nào gọi nó.
 */
@Component
public class DefaultRoleProvisioner {

    private final RoleRepository roles;
    private final RolePermissionRepository rolePermissions;
    private final PermissionRepository permissions;

    DefaultRoleProvisioner(
            RoleRepository roles, RolePermissionRepository rolePermissions, PermissionRepository permissions) {
        this.roles = roles;
        this.rolePermissions = rolePermissions;
        this.permissions = permissions;
    }

    /**
     * Tạo các vai trò mẫu chưa có trong tenant hiện tại.
     *
     * @return số vai trò đã tạo mới
     */
    @Transactional
    public int provision() {
        Map<String, Permission> catalog =
                permissions.findAll().stream().collect(Collectors.toMap(Permission::getCode, permission -> permission));
        Set<String> existing = new HashSet<>();
        roles.findAll().forEach(role -> existing.add(role.getName()));
        int created = 0;
        for (Template template : DefaultRoleTemplates.ALL) {
            if (existing.contains(template.name())) {
                continue;
            }
            Role role = roles.saveAndFlush(new Role(template.name(), template.description()));
            List<Permission> granted = template.permissions().stream()
                    .map(catalog::get)
                    .filter(java.util.Objects::nonNull)
                    .toList();
            for (Permission permission : granted) {
                rolePermissions.save(new RolePermission(role.requireId(), permission.getId()));
            }
            created++;
        }
        rolePermissions.flush();
        return created;
    }
}
