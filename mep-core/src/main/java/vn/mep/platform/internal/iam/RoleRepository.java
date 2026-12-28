package vn.mep.platform.internal.iam;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Vai trò của tenant hiện tại. Gọi trong transaction của service (phương thức khai báo thêm không tự mở transaction). */
public interface RoleRepository extends JpaRepository<Role, UUID>, JpaSpecificationExecutor<Role> {

    boolean existsByName(String name);

    Optional<Role> findByName(String name);

    List<Role> findByIdIn(Collection<UUID> ids);

    /**
     * Nạp vai trò kèm tăng {@code version} lúc flush: sửa tập quyền chỉ đổi các dòng {@code role_permission}, không đổi
     * dòng {@code role}, nên không tăng thì {@code ETag} đứng yên và hai người sửa quyền ghi đè nhau mà không có 409.
     */
    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @Query("select r from Role r where r.id = :id")
    Optional<Role> findForUpdate(@Param("id") UUID id);
}
