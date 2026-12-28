package vn.mep.platform.internal.iam;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.transaction.annotation.Transactional;

/** Hồ sơ người dùng của tenant hiện tại (RLS lọc theo transaction). */
public interface AppUserRepository extends JpaRepository<AppUser, UUID>, JpaSpecificationExecutor<AppUser> {

    @Transactional(readOnly = true)
    boolean existsByIdAndStatus(UUID id, AppUserStatus status);
}
