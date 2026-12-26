package vn.mep.manufacturing.internal.station;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Trạm của tenant hiện tại. Gọi trong transaction của service. */
interface StationRepository extends JpaRepository<Station, UUID> {

    @Query("select s from Station s where lower(s.code) = lower(:code)")
    Optional<Station> ofCode(@Param("code") String code);

    Optional<Station> findByUserIdAndStatus(UUID userId, StationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Station s where s.id = :id")
    Optional<Station> findForUpdate(@Param("id") UUID id);
}
