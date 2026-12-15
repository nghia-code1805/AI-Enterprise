package vn.mep.accounting.internal.openitem;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ClearingRepository extends JpaRepository<Clearing, UUID> {

    /** Lần khớp lọc theo đối tượng và trạng thái; tham số trống là không lọc. */
    @Query("""
            select c from Clearing c
            where (:partnerId is null or c.partnerId = :partnerId)
              and (:status is null or c.status = :status)
            """)
    Page<Clearing> search(
            @Param("partnerId") @Nullable UUID partnerId,
            @Param("status") @Nullable ClearingStatus status,
            Pageable pageable);

    @Query("select l from ClearingLine l where l.clearingId = :clearingId order by l.id")
    List<ClearingLine> linesOf(@Param("clearingId") UUID clearingId);

    @Query("select l from ClearingLine l where l.openItemId = :openItemId order by l.id")
    List<ClearingLine> linesOfItem(@Param("openItemId") UUID openItemId);

    @Query("select c from Clearing c where c.id in :ids order by c.createdAt, c.id")
    List<Clearing> findAllByIdIn(@Param("ids") Collection<UUID> ids);
}
