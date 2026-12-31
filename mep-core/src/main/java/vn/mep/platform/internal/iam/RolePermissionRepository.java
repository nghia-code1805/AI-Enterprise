package vn.mep.platform.internal.iam;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Quyền của các vai trò trong tenant hiện tại. Gọi trong transaction của service. */
public interface RolePermissionRepository extends JpaRepository<RolePermission, UUID> {

    List<RolePermission> findByRoleId(UUID roleId);

    List<RolePermission> findByRoleIdIn(Collection<UUID> roleIds);

    /** Số quyền chỉ có hiệu lực ở toàn doanh nghiệp của mỗi vai trò; vai trò không có quyền nào như vậy thì không có mặt. */
    @Query("""
            select rp.roleId as roleId, count(p) as permissions from RolePermission rp, Permission p
            where p.id = rp.permissionId and p.wholeTenant = true and rp.roleId in :roleIds
            group by rp.roleId
            """)
    List<WholeTenantCount> countWholeTenant(@Param("roleIds") Collection<UUID> roleIds);

    /** Kết quả của {@link #countWholeTenant}. */
    interface WholeTenantCount {

        UUID getRoleId();

        long getPermissions();
    }
}
