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

/** Dự báo nhu cầu của tenant hiện tại. Gọi trong transaction của service. */
interface DemandForecastRepository extends JpaRepository<DemandForecast, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from DemandForecast f where f.id = :id")
    Optional<DemandForecast> findForUpdate(@Param("id") UUID id);

    boolean existsByItemIdAndMonth(UUID itemId, LocalDate month);

    Page<DemandForecast> findByMonthBetween(LocalDate from, LocalDate to, Pageable pageable);

    List<DemandForecast> findByMonthBetween(LocalDate from, LocalDate to);
}
