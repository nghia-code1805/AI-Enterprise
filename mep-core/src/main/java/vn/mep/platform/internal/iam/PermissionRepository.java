package vn.mep.platform.internal.iam;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Danh mục quyền (global, chỉ đọc). Gọi trong transaction của service. */
public interface PermissionRepository extends JpaRepository<Permission, UUID> {

    List<Permission> findAllByOrderByCodeAsc();

    List<Permission> findByCodeIn(Collection<String> codes);

    List<Permission> findByIdIn(Collection<UUID> ids);
}
