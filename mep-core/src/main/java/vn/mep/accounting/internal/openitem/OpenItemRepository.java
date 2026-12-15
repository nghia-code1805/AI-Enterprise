package vn.mep.accounting.internal.openitem;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface OpenItemRepository extends JpaRepository<OpenItem, UUID> {

    /** Khoản mở lọc theo đối tượng, số hiệu và trạng thái; tham số trống là không lọc. */
    @Query("""
            select o from OpenItem o
            where (:partnerId is null or o.partnerId = :partnerId)
              and (:accountCode is null or o.accountCode = :accountCode)
              and (:status is null or o.status = :status)
            """)
    Page<OpenItem> search(
            @Param("partnerId") @Nullable UUID partnerId,
            @Param("accountCode") @Nullable String accountCode,
            @Param("status") @Nullable OpenItemStatus status,
            Pageable pageable);
}
