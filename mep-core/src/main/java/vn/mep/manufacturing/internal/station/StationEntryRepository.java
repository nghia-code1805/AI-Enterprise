package vn.mep.manufacturing.internal.station;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dòng việc ở trạm của tenant hiện tại. Gọi trong transaction của service. */
interface StationEntryRepository extends JpaRepository<StationEntry, UUID> {

    @Query("select e from StationEntry e where e.employeeId = :employeeId and e.finishedAt is null")
    Optional<StationEntry> openOf(@Param("employeeId") UUID employeeId);

    /** Việc của một người ở trạm: việc đang mở và việc bắt đầu từ {@code since}, mới nhất trước. */
    @Query("""
            select e from StationEntry e where e.stationId = :stationId and e.employeeId = :employeeId
                and (e.finishedAt is null or e.startedAt >= :since)
            order by e.startedAt desc, e.id desc
            """)
    List<StationEntry> recentOf(
            @Param("stationId") UUID stationId, @Param("employeeId") UUID employeeId, @Param("since") Instant since);
}
