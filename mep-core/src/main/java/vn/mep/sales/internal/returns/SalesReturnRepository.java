package vn.mep.sales.internal.returns;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Chứng từ trả lại, giảm giá của tenant hiện tại. Gọi trong transaction của service. */
interface SalesReturnRepository extends JpaRepository<SalesReturn, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của chứng từ). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from SalesReturn r where r.id = :id")
    Optional<SalesReturn> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from SalesReturn r where r.id = :id")
    Optional<SalesReturn> findForUpdate(@Param("id") UUID id);

    @Query("select r from SalesReturn r where r.docDate between :from and :to"
            + " and (:status is null or r.status = :status)"
            + " and (:invoiceId is null or r.invoiceId = :invoiceId)")
    Page<SalesReturn> search(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("status") @Nullable DocumentStatus status,
            @Param("invoiceId") @Nullable UUID invoiceId,
            Pageable pageable);
}
