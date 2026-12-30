package vn.mep.sales.internal.pricelist;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Bảng giá của tenant hiện tại. Gọi trong transaction của service. */
interface PriceListRepository extends JpaRepository<PriceList, UUID>, JpaSpecificationExecutor<PriceList> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của bảng giá). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select p from PriceList p where p.id = :id")
    Optional<PriceList> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PriceList p where p.id = :id")
    Optional<PriceList> findForUpdate(@Param("id") UUID id);

    @Query("select count(p) > 0 from PriceList p where lower(p.code) = lower(:code)")
    boolean existsByCodeIgnoreCase(@Param("code") String code);
}
