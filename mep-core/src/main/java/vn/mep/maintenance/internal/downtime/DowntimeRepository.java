package vn.mep.maintenance.internal.downtime;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Lần dừng máy của tenant hiện tại. Gọi trong transaction của service. */
interface DowntimeRepository extends JpaRepository<Downtime, UUID> {

    /** Các lần dừng có phần nằm trong khoảng từ {@code from} tới trước {@code until}. */
    @Query("select d from Downtime d where (:equipmentId is null or d.equipmentId = :equipmentId)"
            + " and (:reason is null or d.reason = :reason)"
            + " and (:ongoing = false or (d.endedAt is null and d.cancelledAt is null))"
            + " and d.startedAt < :until and (d.endedAt is null or d.endedAt > :from)")
    Page<Downtime> page(
            @Param("equipmentId") @Nullable UUID equipmentId,
            @Param("reason") @Nullable DowntimeReason reason,
            @Param("ongoing") boolean ongoing,
            @Param("from") Instant from,
            @Param("until") Instant until,
            Pageable pageable);

    /** Các lần dừng chưa hủy của thiết bị chồng giờ với khoảng từ {@code from} tới trước {@code until}, không kể {@code exceptId}. */
    @Query("select d from Downtime d where d.equipmentId = :equipmentId and d.id <> :exceptId and d.cancelledAt is null"
            + " and d.startedAt < :until and (d.endedAt is null or d.endedAt > :from) order by d.startedAt")
    List<Downtime> overlapping(
            @Param("equipmentId") UUID equipmentId,
            @Param("exceptId") UUID exceptId,
            @Param("from") Instant from,
            @Param("until") Instant until,
            Limit limit);
}
