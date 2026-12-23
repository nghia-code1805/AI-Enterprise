package vn.mep.manufacturing.internal.planning;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Giá kế hoạch của tenant hiện tại. Gọi trong transaction của service. */
interface PlannedCostRepository extends JpaRepository<PlannedCost, UUID> {

    Page<PlannedCost> findByItemId(UUID itemId, Pageable pageable);

    /** Giá hiệu lực ở {@code onDate}: ngày lớn nhất không sau ngày hỏi, cùng ngày thì dòng ghi sau cùng. */
    Optional<PlannedCost> findFirstByItemIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDescSeqDesc(
            UUID itemId, LocalDate onDate);
}
