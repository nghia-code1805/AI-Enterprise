package vn.mep.accounting.internal.gl;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Kỳ kế toán của tenant hiện tại. Gọi trong transaction của service. */
public interface FiscalPeriodRepository extends JpaRepository<FiscalPeriod, UUID> {

    List<FiscalPeriod> findByFiscalYearOrderByPeriodNo(int fiscalYear);

    boolean existsByFiscalYear(int fiscalYear);

    boolean existsByStatus(FiscalPeriodStatus status);

    @Query("select min(p.fiscalYear) from FiscalPeriod p")
    Optional<Integer> minYear();

    @Query("select max(p.fiscalYear) from FiscalPeriod p")
    Optional<Integer> maxYear();

    /**
     * Kỳ chứa ngày {@code date}, khóa chia sẻ ({@code FOR SHARE}): ghi sổ giữ khóa này tới commit nên việc khóa kỳ (khóa dòng
     * {@code FOR UPDATE}) chờ bút toán đang ghi và ngược lại.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select p from FiscalPeriod p where p.startDate <= :date and p.endDate >= :date")
    Optional<FiscalPeriod> findForShareContaining(@Param("date") LocalDate date);

    /** Nạp và khóa dòng ({@code FOR UPDATE}) để khóa hoặc mở lại kỳ. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from FiscalPeriod p where p.id = :id")
    Optional<FiscalPeriod> findForUpdate(@Param("id") UUID id);

    /** Kỳ ngay trước (theo thời gian) kỳ bắt đầu ở {@code startDate}, nếu có. */
    Optional<FiscalPeriod> findFirstByStartDateBeforeOrderByStartDateDesc(LocalDate startDate);

    /** Kỳ ngay sau (theo thời gian) kỳ bắt đầu ở {@code startDate}, nếu có. */
    Optional<FiscalPeriod> findFirstByStartDateAfterOrderByStartDateAsc(LocalDate startDate);
}
