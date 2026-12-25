package vn.mep.maintenance.internal.equipment;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Chỉ số giờ máy. Thứ tự của một đồng hồ là ngày đọc rồi thứ tự ghi. */
interface MeterReadingRepository extends JpaRepository<MeterReading, UUID> {

    @Query("select r from MeterReading r where r.equipmentId = :equipmentId")
    Page<MeterReading> page(@Param("equipmentId") UUID equipmentId, Pageable pageable);

    /** Các dòng còn hiệu lực tới hết ngày {@code day}, mới nhất trước. */
    @Query("select r from MeterReading r where r.equipmentId = :equipmentId and r.voidedAt is null and r.readOn <= :day"
            + " order by r.readOn desc, r.seq desc")
    List<MeterReading> upTo(@Param("equipmentId") UUID equipmentId, @Param("day") LocalDate day, Limit limit);

    /** Các dòng còn hiệu lực sau ngày {@code day}, cũ nhất trước. */
    @Query("select r from MeterReading r where r.equipmentId = :equipmentId and r.voidedAt is null and r.readOn > :day"
            + " order by r.readOn, r.seq")
    List<MeterReading> after(@Param("equipmentId") UUID equipmentId, @Param("day") LocalDate day, Limit limit);

    /** Có kế hoạch lấy mốc giờ ở dòng này trở đi. */
    @Query("select count(p) > 0 from MaintenancePlan p where p.equipmentId = :equipmentId and p.hourSource = 'METER'"
            + " and p.cycleStartOn >= :day")
    boolean usedByPlan(@Param("equipmentId") UUID equipmentId, @Param("day") LocalDate day);
}
