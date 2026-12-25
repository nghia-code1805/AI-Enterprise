package vn.mep.hr.internal.timeclock;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Thẻ chấm công của tenant hiện tại. Gọi trong transaction của service. */
interface TimeCardRepository extends JpaRepository<TimeCard, UUID> {

    @Query("select c from TimeCard c where (:employeeId is null or c.employeeId = :employeeId)")
    Page<TimeCard> search(@Param("employeeId") @Nullable UUID employeeId, Pageable pageable);

    List<TimeCard> findByCardNo(String cardNo);

    /** Thẻ của các nhân viên còn hiệu lực ít nhất một ngày trong {@code [from, to]}. */
    @Query("""
            select c from TimeCard c
            where c.employeeId in :employees and c.validFrom <= :to and (c.validTo is null or c.validTo >= :from)
            """)
    List<TimeCard> ofEmployees(
            @Param("employees") Collection<UUID> employees, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
