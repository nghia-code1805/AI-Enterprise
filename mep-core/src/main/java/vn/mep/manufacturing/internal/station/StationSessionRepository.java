package vn.mep.manufacturing.internal.station;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Phiên ở trạm của tenant hiện tại. Gọi trong transaction của service. */
interface StationSessionRepository extends JpaRepository<StationSession, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StationSession s where s.id = :id and s.stationId = :stationId")
    Optional<StationSession> findForUpdate(@Param("id") UUID id, @Param("stationId") UUID stationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StationSession s where s.stationId = :stationId and s.closedAt is null")
    List<StationSession> openForUpdate(@Param("stationId") UUID stationId);
}
