package vn.mep.purchasing.internal.rfq;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Yêu cầu báo giá của tenant hiện tại. Gọi trong transaction của service. */
interface RfqRepository extends JpaRepository<Rfq, UUID> {

    /** Nạp, khóa và tăng phiên bản ngay (đổi nhà cung cấp, giá phải đổi {@code ETag} của yêu cầu). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from Rfq r where r.id = :id")
    Optional<Rfq> findForChange(@Param("id") UUID id);

    @Query("select count(r) > 0 from Rfq r where lower(r.code) = lower(:code)")
    boolean existsByCodeIgnoreCase(@Param("code") String code);

    Page<Rfq> findByStatus(RfqStatus status, Pageable pageable);
}
