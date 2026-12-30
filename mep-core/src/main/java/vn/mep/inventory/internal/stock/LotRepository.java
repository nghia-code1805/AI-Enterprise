package vn.mep.inventory.internal.stock;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface LotRepository extends JpaRepository<Lot, UUID> {

    @Query("select l from Lot l where l.itemId = :itemId and lower(l.lotNo) = lower(:lotNo)")
    Optional<Lot> findByItemAndNo(@Param("itemId") UUID itemId, @Param("lotNo") String lotNo);

    /** Số chỗ khác đang dùng lô: dòng của phiếu kho khác, dòng tồn, dòng kiểm kê. */
    @Query("""
            select (select count(l) from StockMoveLine l where l.lotId = :lotId and l.stockMove.id <> :exceptMove)
                 + (select count(b) from StockLocationBalanceRow b where b.lotId = :lotId)
                 + (select count(c) from StockCountLine c where c.lotId = :lotId)
            """)
    long countUses(@Param("lotId") UUID lotId, @Param("exceptMove") UUID exceptMove);

    Page<Lot> findByItemId(UUID itemId, Pageable pageable);
}
