package vn.mep.manufacturing.internal.workcenter;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Gọi trong transaction của service, dưới RLS của tenant hiện tại. */
interface CapacityDayRepository extends JpaRepository<CapacityDay, UUID> {

    @Query("select max(d.workDate) from CapacityDay d where d.workCenterId = :center")
    Optional<LocalDate> lastClosed(@Param("center") UUID workCenterId);

    Optional<CapacityDay> findByWorkCenterIdAndWorkDate(UUID workCenterId, LocalDate workDate);
}
