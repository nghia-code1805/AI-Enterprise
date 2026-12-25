package vn.mep.maintenance.internal.plan;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Phụ tùng dự kiến của tenant hiện tại. Gọi trong transaction của service. */
public interface PlanPartRepository extends JpaRepository<PlanPart, UUID> {

    /** Mọi dòng, kể cả dòng đã bỏ. */
    @Query("select p from PlanPart p where p.maintenancePlanId = :planId order by p.lineNo")
    List<PlanPart> allOf(@Param("planId") UUID planId);

    /** Danh sách đang dùng. */
    @Query("select p from PlanPart p where p.maintenancePlanId = :planId and p.quantity > 0 order by p.lineNo")
    List<PlanPart> of(@Param("planId") UUID planId);
}
