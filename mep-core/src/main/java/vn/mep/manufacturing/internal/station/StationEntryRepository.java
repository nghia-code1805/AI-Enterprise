package vn.mep.manufacturing.internal.station;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dòng việc ở trạm của tenant hiện tại. Gọi trong transaction của service. */
interface StationEntryRepository extends JpaRepository<StationEntry, UUID> {

    @Query(
            "select e from StationEntry e where e.employeeId = :employeeId and e.finishedAt is null and e.voidedAt is null")
    Optional<StationEntry> openOf(@Param("employeeId") UUID employeeId);

    /** Việc của một người ở trạm, kể cả dòng quản đốc bổ sung hay đã loại: việc đang mở và việc bắt đầu từ {@code since}, mới nhất trước. */
    @Query("""
            select e from StationEntry e where (e.stationId = :stationId or e.stationId is null) and e.employeeId = :employeeId
                and ((e.finishedAt is null and e.voidedAt is null) or e.startedAt >= :since)
            order by e.startedAt desc, e.id desc
            """)
    List<StationEntry> recentOf(
            @Param("stationId") UUID stationId, @Param("employeeId") UUID employeeId, @Param("since") Instant since);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from StationEntry e where e.id = :id")
    Optional<StationEntry> findForUpdate(@Param("id") UUID id);

    /** Người làm của dòng, không nạp thực thể: phải khóa theo người trước rồi mới đọc dòng. */
    @Query("select e.employeeId from StationEntry e where e.id = :id")
    Optional<UUID> employeeOf(@Param("id") UUID id);

    /** Dòng còn hiệu lực của một người có giờ chồng với {@code [from, to)}; việc đang mở coi như chưa hết. */
    @Query("""
            select e from StationEntry e where e.employeeId = :employeeId and e.id <> :exceptId and e.voidedAt is null
                and e.startedAt < :to and (e.finishedAt is null or e.finishedAt > :from) order by e.startedAt
            """)
    List<StationEntry> overlapping(
            @Param("employeeId") UUID employeeId,
            @Param("exceptId") UUID exceptId,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /** Mọi dòng của một ca, kể cả dòng đã loại, theo giờ bắt đầu. */
    @Query("""
            select e from StationEntry e
            where e.workDate = :date and lower(e.shiftCode) = lower(:shift)
                and e.workCenterId in (select c.id from WorkCenter c where c.orgUnitId = :orgUnitId)
            order by e.startedAt, e.id
            """)
    List<StationEntry> ofShift(
            @Param("orgUnitId") UUID orgUnitId, @Param("date") LocalDate date, @Param("shift") String shift);

    /** Như {@link #ofShift}, chỉ dòng còn hiệu lực, giữ khóa tới hết transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e from StationEntry e
            where e.workDate = :date and lower(e.shiftCode) = lower(:shift) and e.voidedAt is null
                and e.workCenterId in (select c.id from WorkCenter c where c.orgUnitId = :orgUnitId)
            order by e.id
            """)
    List<StationEntry> ofShiftForUpdate(
            @Param("orgUnitId") UUID orgUnitId, @Param("date") LocalDate date, @Param("shift") String shift);

    /** Dòng còn hiệu lực trên các máy, của mọi ca, có giờ chồng với {@code [from, to)}. */
    @Query("""
            select e from StationEntry e where e.equipmentId in :machines and e.voidedAt is null
                and e.startedAt < :to and (e.finishedAt is null or e.finishedAt > :from)
            """)
    List<StationEntry> onMachines(
            @Param("machines") Set<UUID> machines, @Param("from") Instant from, @Param("to") Instant to);

    /**
     * @param unreported chỉ dòng còn hiệu lực chưa vào phiếu nào
     * @param unfinished chỉ việc đang mở
     */
    @Query("""
            select e from StationEntry e
            where e.workDate between :from and :to and (:shift is null or lower(e.shiftCode) = lower(cast(:shift as string)))
                and e.workCenterId in (select c.id from WorkCenter c where c.orgUnitId = :orgUnitId)
                and (:unreported = false or (e.operationReportId is null and e.voidedAt is null))
                and (:unfinished = false or (e.finishedAt is null and e.voidedAt is null))
            """)
    Page<StationEntry> page(
            @Param("orgUnitId") UUID orgUnitId,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("shift") @Nullable String shift,
            @Param("unreported") boolean unreported,
            @Param("unfinished") boolean unfinished,
            Pageable pageable);
}
