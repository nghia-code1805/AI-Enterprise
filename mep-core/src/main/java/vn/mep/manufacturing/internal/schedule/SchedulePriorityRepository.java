package vn.mep.manufacturing.internal.schedule;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Thứ tự ưu tiên của tenant hiện tại. Gọi trong transaction của service. */
interface SchedulePriorityRepository extends JpaRepository<SchedulePriority, UUID> {

    Optional<SchedulePriority> findByProductionOrderId(UUID productionOrderId);

    /** Của các lệnh chưa đóng. */
    @Query(
            "select p from SchedulePriority p where exists (select 1 from ProductionOrder o where o.id = p.productionOrderId"
                    + " and o.closedOn is null)")
    Page<SchedulePriority> ofOpenOrders(Pageable pageable);
}
