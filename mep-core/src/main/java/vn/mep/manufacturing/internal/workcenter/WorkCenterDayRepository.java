package vn.mep.manufacturing.internal.workcenter;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Gọi trong transaction của service, dưới RLS của tenant hiện tại. */
interface WorkCenterDayRepository extends JpaRepository<WorkCenterDay, UUID> {

    Optional<WorkCenterDay> findByWorkCenterIdAndWorkDate(UUID workCenterId, LocalDate workDate);

    @Query("""
            select d from WorkCenterDay d where d.workCenterId = :center and d.workDate between :from and :to order by d.workDate
            """)
    List<WorkCenterDay> between(
            @Param("center") UUID workCenterId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
