package vn.mep.inventory.internal.stock;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface CostingPolicyRepository extends JpaRepository<CostingPolicy, UUID> {

    @Query("select p from CostingPolicy p")
    Optional<CostingPolicy> findCurrent();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from CostingPolicy p")
    Optional<CostingPolicy> findForUpdate();
}
