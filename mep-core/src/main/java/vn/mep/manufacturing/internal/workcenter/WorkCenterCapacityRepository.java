package vn.mep.manufacturing.internal.workcenter;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Gọi trong transaction của service, dưới RLS của tenant hiện tại. */
interface WorkCenterCapacityRepository extends JpaRepository<WorkCenterCapacity, UUID> {

    Optional<WorkCenterCapacity> findByWorkCenterId(UUID workCenterId);

    record Row(String code, WorkCenterCapacity capacity) {}

    @Query("""
            select new vn.mep.manufacturing.internal.workcenter.WorkCenterCapacityRepository$Row(w.code, c)
            from WorkCenterCapacity c join WorkCenter w on w.id = c.workCenterId
            where w.status = vn.mep.manufacturing.internal.workcenter.WorkCenterStatus.ACTIVE order by w.code
            """)
    List<Row> ofActiveCenters();

    /** Trung tâm chưa chốt giờ kế hoạch của {@code day}. */
    @Query("""
            select c from WorkCenterCapacity c where c.since <= :day and not exists (
                select 1 from CapacityDay d where d.workCenterId = c.workCenterId and d.workDate = :day)
            order by c.workCenterId
            """)
    List<WorkCenterCapacity> notClosedOn(@Param("day") LocalDate day, Limit limit);
}
