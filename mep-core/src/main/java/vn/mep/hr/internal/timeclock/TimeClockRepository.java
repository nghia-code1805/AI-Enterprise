package vn.mep.hr.internal.timeclock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Máy chấm công của tenant hiện tại. Gọi trong transaction của service. */
interface TimeClockRepository extends JpaRepository<TimeClock, UUID> {

    @Query("select c from TimeClock c order by c.code")
    List<TimeClock> all();

    @Query("select c from TimeClock c where lower(c.code) = lower(:code)")
    Optional<TimeClock> ofCode(@Param("code") String code);
}
