package vn.mep.sales.internal.returns;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Chứng từ trả lại, giảm giá của tenant hiện tại. Gọi trong transaction của service. */
interface SalesReturnRepository extends JpaRepository<SalesReturn, UUID>, JpaSpecificationExecutor<SalesReturn> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của chứng từ). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from SalesReturn r where r.id = :id")
    Optional<SalesReturn> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from SalesReturn r where r.id = :id")
    Optional<SalesReturn> findForUpdate(@Param("id") UUID id);
}
