package vn.mep.inventory.internal.count;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Biên bản kiểm kê của tenant hiện tại. Gọi trong transaction của service. */
interface StockCountRepository extends JpaRepository<StockCount, UUID>, JpaSpecificationExecutor<StockCount> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của biên bản). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select c from StockCount c where c.id = :id")
    Optional<StockCount> findForLineEdit(@Param("id") UUID id);
}
