package vn.mep.accounting.internal.opening;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Đọc dòng {@link OpeningDeferredLine} theo trang (một phần tới 2000 dòng nên không trả cả phần một lần). */
interface OpeningDeferredLineRepository extends JpaRepository<OpeningDeferredLine, UUID> {

    @Query("select l from OpeningDeferredLine l where l.openingBalance.id = :id")
    Page<OpeningDeferredLine> page(@Param("id") UUID openingBalanceId, Pageable pageable);
}
