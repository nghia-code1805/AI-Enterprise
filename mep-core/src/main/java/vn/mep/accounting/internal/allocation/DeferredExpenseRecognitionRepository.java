package vn.mep.accounting.internal.allocation;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Chứng từ ghi nhận chi phí chờ phân bổ của tenant hiện tại. Gọi trong transaction của service. */
interface DeferredExpenseRecognitionRepository extends JpaRepository<DeferredExpenseRecognition, UUID> {

    /** Nạp và khóa dòng ({@code FOR UPDATE}): hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from DeferredExpenseRecognition r where r.id = :id")
    Optional<DeferredExpenseRecognition> findForUpdate(@Param("id") UUID id);

    Optional<DeferredExpenseRecognition> findByReversalOfId(UUID reversalOfId);

    Page<DeferredExpenseRecognition> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<DeferredExpenseRecognition> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /** Có chứng từ ghi nhận khác chưa ghi sổ đang giữ mã thẻ này không (không phân biệt hoa thường). */
    @Query("""
            select count(r) > 0 from DeferredExpenseRecognition r
            where lower(r.cardCode) = lower(:code) and r.id <> :self and r.status <> :posted
            """)
    boolean existsOtherUnpostedWithCode(
            @Param("code") String code, @Param("self") UUID self, @Param("posted") DocumentStatus posted);

    /** Số chứng từ chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query(
            "select count(r) from DeferredExpenseRecognition r where r.docDate between :from and :to and r.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
