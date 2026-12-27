package vn.mep.accounting.internal.allocation;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Thẻ chi phí chờ phân bổ của tenant hiện tại. Gọi trong transaction của service. */
interface DeferredExpenseRepository extends JpaRepository<DeferredExpense, UUID> {

    /** Mã đang được một thẻ chưa hủy giữ; mã của thẻ đã hủy dùng lại được (ADR 0070). */
    @Query("""
            select count(d) > 0 from DeferredExpense d where lower(d.code) = lower(:code)
              and d.status <> vn.mep.accounting.internal.allocation.DeferredExpenseStatus.CANCELLED
            """)
    boolean existsByCodeIgnoreCase(@Param("code") String code);

    /** Nạp và khóa dòng ({@code FOR UPDATE}) các thẻ, theo id để các lần ghi đồng thời khóa cùng thứ tự. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DeferredExpense d where d.id in :ids order by d.id")
    List<DeferredExpense> findAllForUpdate(@Param("ids") Collection<UUID> ids);

    /** Thẻ đang phân bổ, theo mã. */
    @Query(
            "select d from DeferredExpense d where d.status = vn.mep.accounting.internal.allocation.DeferredExpenseStatus.ACTIVE order by d.code")
    List<DeferredExpense> findActiveOrderByCode();

    Optional<DeferredExpense> findByRecognitionId(UUID recognitionId);

    /** Như {@link #findByRecognitionId} và khóa dòng. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DeferredExpense d where d.recognitionId = :id")
    Optional<DeferredExpense> findByRecognitionForUpdate(@Param("id") UUID recognitionId);

    @Query("select d from DeferredExpense d where d.orgUnitId = :orgUnitId")
    Page<DeferredExpense> findByOrgUnit(@Param("orgUnitId") UUID orgUnitId, Pageable pageable);
}
