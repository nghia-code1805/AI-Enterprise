package vn.mep.manufacturing.internal.planning;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dòng kế hoạch của tenant hiện tại. Gọi trong transaction của service. */
interface PlanLineRepository extends JpaRepository<PlanLine, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PlanLine p where p.id = :id")
    Optional<PlanLine> findForUpdate(@Param("id") UUID id);

    Page<PlanLine> findByDueDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    List<PlanLine> findByDueDateBetween(LocalDate from, LocalDate to);
}
