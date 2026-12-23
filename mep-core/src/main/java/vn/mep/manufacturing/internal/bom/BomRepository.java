package vn.mep.manufacturing.internal.bom;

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
import vn.mep.manufacturing.internal.VersionStatus;

/** BOM của tenant hiện tại. Gọi trong transaction của service. */
interface BomRepository extends JpaRepository<Bom, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của BOM). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select b from Bom b where b.id = :id")
    Optional<Bom> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Bom b where b.id = :id")
    Optional<Bom> findForUpdate(@Param("id") UUID id);

    @Query("select coalesce(max(b.versionNo), 0) from Bom b where b.itemId = :itemId")
    int lastVersionNo(@Param("itemId") UUID itemId);

    boolean existsByItemIdAndStatus(UUID itemId, VersionStatus status);

    boolean existsByItemIdAndStatusAndEffectiveFrom(UUID itemId, VersionStatus status, LocalDate effectiveFrom);

    Optional<Bom> findFirstByItemIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UUID itemId, VersionStatus status, LocalDate onDate);

    Page<Bom> findByItemId(UUID itemId, Pageable pageable);

    Page<Bom> findByStatus(VersionStatus status, Pageable pageable);

    Page<Bom> findByItemIdAndStatus(UUID itemId, VersionStatus status, Pageable pageable);

    /**
     * Mặt hàng làm ra có nằm trong vật tư của chính BOM {@code bomId} không, đi xuống theo mọi phiên bản đang dùng của các cấp dưới. Vòng
     * mới chỉ có thể đi qua BOM đang xét, nên không cần duyệt cả đồ thị. {@code union} bỏ dòng trùng nên phép duyệt luôn dừng.
     */
    @Query(nativeQuery = true, value = """
            with recursive parts(item_id) as (
                select l.item_id from mfg.bom_line l where l.bom_id = :bomId and l.kind = 'MATERIAL'
                union
                select l.item_id from parts p
                    join mfg.bom b on b.item_id = p.item_id and b.status = 'ACTIVE'
                    join mfg.bom_line l on l.bom_id = b.id and l.kind = 'MATERIAL')
            select exists (select 1 from parts where item_id = :itemId)
            """)
    boolean reachesItself(@Param("bomId") UUID bomId, @Param("itemId") UUID itemId);
}
