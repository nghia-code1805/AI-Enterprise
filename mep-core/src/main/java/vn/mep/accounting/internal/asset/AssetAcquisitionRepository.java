package vn.mep.accounting.internal.asset;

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
import vn.mep.platform.kernel.DocumentStatus;

/** Chứng từ ghi tăng TSCĐ của tenant hiện tại. Gọi trong transaction của service. */
interface AssetAcquisitionRepository extends JpaRepository<AssetAcquisition, UUID> {

    /** Nạp và khóa dòng ({@code FOR UPDATE}): hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AssetAcquisition a where a.id = :id")
    Optional<AssetAcquisition> findForUpdate(@Param("id") UUID id);

    Optional<AssetAcquisition> findByReversalOfId(UUID reversalOfId);

    Page<AssetAcquisition> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<AssetAcquisition> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /** Có chứng từ ghi tăng khác chưa ghi sổ đang giữ mã thẻ này không (không phân biệt hoa thường). */
    @Query("""
            select count(a) > 0 from AssetAcquisition a
            where lower(a.assetCode) = lower(:code) and a.id <> :self and a.status <> :posted
            """)
    boolean existsOtherUnpostedWithCode(
            @Param("code") String code, @Param("self") UUID self, @Param("posted") DocumentStatus posted);

    /** Số chứng từ chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(a) from AssetAcquisition a where a.docDate between :from and :to and a.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
