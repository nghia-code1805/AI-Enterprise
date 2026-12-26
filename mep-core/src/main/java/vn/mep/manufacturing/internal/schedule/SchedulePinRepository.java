package vn.mep.manufacturing.internal.schedule;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Giờ ghim của tenant hiện tại. Gọi trong transaction của service. */
interface SchedulePinRepository extends JpaRepository<SchedulePin, UUID> {

    Optional<SchedulePin> findByOperationId(UUID operationId);

    /** Của các lệnh chưa đóng. */
    @Query("select p from SchedulePin p where exists (select 1 from ProductionOrderOperation op"
            + " where op.id = p.operationId and op.productionOrder.closedOn is null)")
    Page<SchedulePin> ofOpenOrders(Pageable pageable);
}
