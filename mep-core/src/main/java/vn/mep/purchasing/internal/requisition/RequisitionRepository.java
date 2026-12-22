package vn.mep.purchasing.internal.requisition;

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

/** Đề nghị mua của tenant hiện tại. Gọi trong transaction của service. */
public interface RequisitionRepository extends JpaRepository<Requisition, UUID> {

    /** Nạp để sửa dòng: {@code PESSIMISTIC_FORCE_INCREMENT}. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from Requisition r where r.id = :id")
    Optional<Requisition> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Requisition r where r.id = :id")
    Optional<Requisition> findForUpdate(@Param("id") UUID id);

    Page<Requisition> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<Requisition> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);
}
