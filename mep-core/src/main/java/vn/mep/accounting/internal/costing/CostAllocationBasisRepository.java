package vn.mep.accounting.internal.costing;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Tiêu thức chia chi phí của tenant hiện tại. Gọi trong transaction của service. */
interface CostAllocationBasisRepository extends JpaRepository<CostAllocationBasis, UUID> {

    boolean existsByOrgUnitIdAndElement(UUID orgUnitId, CostElement element);

    List<CostAllocationBasis> findAllByOrderByOrgUnitIdAscElementAsc();
}
