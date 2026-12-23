package vn.mep.manufacturing.internal.planning;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Thông số hoạch định của tenant hiện tại. Gọi trong transaction của service. */
interface ItemPlanningRepository extends JpaRepository<ItemPlanning, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ItemPlanning p where p.id = :id")
    Optional<ItemPlanning> findForUpdate(@Param("id") UUID id);

    boolean existsByItemId(UUID itemId);

    Page<ItemPlanning> findByItemId(UUID itemId, Pageable pageable);
}
