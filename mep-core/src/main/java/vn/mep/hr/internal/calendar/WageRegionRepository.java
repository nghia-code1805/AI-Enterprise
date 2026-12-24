package vn.mep.hr.internal.calendar;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Gọi trong transaction của service, dưới RLS của tenant hiện tại. */
interface WageRegionRepository extends JpaRepository<WageRegion, UUID> {

    @Query("select r from WageRegion r order by r.orgUnitId, r.effectiveFrom")
    List<WageRegion> all();

    boolean existsByOrgUnitIdAndEffectiveFrom(UUID orgUnitId, LocalDate effectiveFrom);
}
