package vn.mep.manufacturing.internal.schedule;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Các lần xếp lịch của tenant hiện tại. Gọi trong transaction của service. */
interface ScheduleRunRepository extends JpaRepository<ScheduleRun, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ScheduleRun r where r.id = :id")
    Optional<ScheduleRun> findForUpdate(@Param("id") UUID id);

    /** Không khóa: lần đang xếp giữ khóa dòng của nó tới khi xong. */
    Optional<ScheduleRun> findFirstByStatus(ScheduleRunStatus status);
}
