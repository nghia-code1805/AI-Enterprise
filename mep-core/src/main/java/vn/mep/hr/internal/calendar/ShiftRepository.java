package vn.mep.hr.internal.calendar;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Gọi trong transaction của service, dưới RLS của tenant hiện tại. */
interface ShiftRepository extends JpaRepository<Shift, UUID> {

    @Query("select s from Shift s order by s.code")
    List<Shift> all();

    @Query("select count(s) > 0 from Shift s where lower(s.code) = lower(:code)")
    boolean existsByCodeIgnoreCase(@Param("code") String code);

    @Query("select s from Shift s where lower(s.code) = lower(:code)")
    Optional<Shift> ofCode(@Param("code") String code);

    @Query("select s from Shift s where s.defaultShift")
    Optional<Shift> findDefault();
}
