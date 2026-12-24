package vn.mep.hr.internal.calendar;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Gọi trong transaction của service, dưới RLS của tenant hiện tại. */
interface HolidayRepository extends JpaRepository<Holiday, UUID> {

    @Query("select h from Holiday h where h.holidayDate between :from and :to order by h.holidayDate")
    List<Holiday> between(@Param("from") LocalDate from, @Param("to") LocalDate to);

    boolean existsByHolidayDate(LocalDate holidayDate);
}
