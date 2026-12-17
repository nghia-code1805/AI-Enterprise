package vn.mep.accounting.internal.asset;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Thẻ TSCĐ của tenant hiện tại. Gọi trong transaction của service. */
interface FixedAssetRepository extends JpaRepository<FixedAsset, UUID> {

    @Query("select count(a) > 0 from FixedAsset a where lower(a.code) = lower(:code)")
    boolean existsByCodeIgnoreCase(@Param("code") String code);

    /** Nạp và khóa dòng ({@code FOR UPDATE}) các thẻ, theo id để các lần ghi đồng thời khóa cùng thứ tự. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from FixedAsset a where a.id in :ids order by a.id")
    List<FixedAsset> findAllForUpdate(@Param("ids") Collection<UUID> ids);

    @Query("select a from FixedAsset a order by a.code")
    List<FixedAsset> findAllOrderByCode();

    @Query("select a from FixedAsset a where a.orgUnitId = :orgUnitId")
    Page<FixedAsset> findByOrgUnit(@Param("orgUnitId") UUID orgUnitId, Pageable pageable);
}
