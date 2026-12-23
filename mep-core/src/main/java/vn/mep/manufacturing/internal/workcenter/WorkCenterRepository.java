package vn.mep.manufacturing.internal.workcenter;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Trung tâm công việc của tenant hiện tại. Gọi trong transaction của service. */
public interface WorkCenterRepository extends JpaRepository<WorkCenter, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from WorkCenter w where w.id = :id")
    Optional<WorkCenter> findForUpdate(@Param("id") UUID id);

    /** Khóa chia sẻ: quy trình đang chọn nơi làm này thì việc ngừng dùng phải chờ. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select w from WorkCenter w where w.id = :id")
    Optional<WorkCenter> findForShare(@Param("id") UUID id);

    @Query("select w from WorkCenter w where lower(w.code) = lower(:code)")
    Optional<WorkCenter> findByCodeIgnoreCase(@Param("code") String code);

    Page<WorkCenter> findByOrgUnitId(UUID orgUnitId, Pageable pageable);

    @Query("""
            select count(o) > 0 from RoutingOp o where o.workCenterId = :id
                and o.routing.status = vn.mep.manufacturing.internal.VersionStatus.ACTIVE
            """)
    boolean onActiveRouting(@Param("id") UUID id);
}
