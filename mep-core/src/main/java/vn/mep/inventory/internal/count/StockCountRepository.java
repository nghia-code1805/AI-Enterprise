package vn.mep.inventory.internal.count;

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

/** Biên bản kiểm kê của tenant hiện tại. Gọi trong transaction của service. */
interface StockCountRepository extends JpaRepository<StockCount, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của biên bản). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select c from StockCount c where c.id = :id")
    Optional<StockCount> findForLineEdit(@Param("id") UUID id);

    @Query("select c from StockCount c where c.docDate between :from and :to"
            + " and (:status is null or c.status = :status)"
            + " and (:warehouseId is null or c.warehouseId = :warehouseId)")
    Page<StockCount> search(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("status") @Nullable DocumentStatus status,
            @Param("warehouseId") @Nullable UUID warehouseId,
            Pageable pageable);
}
