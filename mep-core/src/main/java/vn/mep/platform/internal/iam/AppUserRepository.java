package vn.mep.platform.internal.iam;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Hồ sơ người dùng của tenant hiện tại (RLS lọc theo transaction). */
public interface AppUserRepository extends JpaRepository<AppUser, UUID> {}
