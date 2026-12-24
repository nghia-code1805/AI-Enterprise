package vn.mep.manufacturing.internal.mrp;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Các lần chạy MRP của tenant hiện tại. Gọi trong transaction của service. */
interface MrpRunRepository extends JpaRepository<MrpRun, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MrpRun r where r.id = :id")
    Optional<MrpRun> findForUpdate(@Param("id") UUID id);

    /** Không khóa: lần chạy đang tính giữ khóa dòng của nó tới khi xong. */
    Optional<MrpRun> findFirstByStatus(MrpRunStatus status);
}
