package vn.mep.quality.internal.ncr;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** NCR của tenant hiện tại. Gọi trong transaction của service. */
interface NcrRepository extends JpaRepository<Ncr, UUID> {

    /** Tổng số lượng của các NCR khác {@code except} cùng một phiếu kiểm tra. */
    @Query("""
            select coalesce(sum(n.quantity), 0) from Ncr n
            where n.inspectionId = :inspectionId and (:except is null or n.id <> :except)
            """)
    BigDecimal quantityOfInspection(@Param("inspectionId") UUID inspectionId, @Param("except") @Nullable UUID except);

    @Query("""
            select n from Ncr n
            where n.docDate between :from and :to and (:status is null or n.status = :status)
                and (:inspectionId is null or n.inspectionId = :inspectionId)
            """)
    Page<Ncr> search(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("status") @Nullable DocumentStatus status,
            @Param("inspectionId") @Nullable UUID inspectionId,
            Pageable pageable);
}
