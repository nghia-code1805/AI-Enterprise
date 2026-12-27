package vn.mep.accounting.internal.asset;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Thẻ TSCĐ của tenant hiện tại. Gọi trong transaction của service. */
interface FixedAssetRepository extends JpaRepository<FixedAsset, UUID> {

    /** Mã đang được một thẻ chưa hủy giữ; mã của thẻ đã hủy dùng lại được (ADR 0070). */
    @Query("""
            select count(a) > 0 from FixedAsset a where lower(a.code) = lower(:code)
              and a.status <> vn.mep.accounting.internal.asset.FixedAssetStatus.CANCELLED
            """)
    boolean existsByCodeIgnoreCase(@Param("code") String code);

    /** Nạp và khóa dòng ({@code FOR UPDATE}) các thẻ, theo id để các lần ghi đồng thời khóa cùng thứ tự. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from FixedAsset a where a.id in :ids order by a.id")
    List<FixedAsset> findAllForUpdate(@Param("ids") Collection<UUID> ids);

    /** Thẻ đang dùng, theo mã. */
    @Query(
            "select a from FixedAsset a where a.status = vn.mep.accounting.internal.asset.FixedAssetStatus.ACTIVE order by a.code")
    List<FixedAsset> findActiveOrderByCode();

    Optional<FixedAsset> findByAcquisitionId(UUID acquisitionId);

    /** Như {@link #findByAcquisitionId} và khóa dòng. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from FixedAsset a where a.acquisitionId = :id")
    Optional<FixedAsset> findByAcquisitionForUpdate(@Param("id") UUID acquisitionId);

    /** Thẻ do chứng từ của module khác sinh ra (hóa đơn mua tài sản). */
    @Query("select a from FixedAsset a where a.sourceDocType = :type and a.sourceDocId = :id order by a.code")
    List<FixedAsset> findBySource(@Param("type") String type, @Param("id") UUID id);

    /** Như {@link #findBySource} và khóa dòng, theo id. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from FixedAsset a where a.sourceDocType = :type and a.sourceDocId = :id order by a.id")
    List<FixedAsset> findBySourceForUpdate(@Param("type") String type, @Param("id") UUID id);

    @Query("select a from FixedAsset a where a.orgUnitId = :orgUnitId")
    Page<FixedAsset> findByOrgUnit(@Param("orgUnitId") UUID orgUnitId, Pageable pageable);
}
