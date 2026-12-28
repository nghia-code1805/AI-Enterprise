package vn.mep.platform.internal.iam;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Các lần giao vai trò trong tenant hiện tại. Gọi trong transaction của service. */
public interface UserRoleRepository extends JpaRepository<UserRole, UUID> {

    List<UserRole> findByUserId(UUID userId);

    List<UserRole> findByUserIdIn(Collection<UUID> userIds);

    List<UserRole> findByRoleId(UUID roleId);

    boolean existsByRoleId(UUID roleId);
}
