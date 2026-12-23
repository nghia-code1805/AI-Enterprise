package vn.mep.manufacturing.internal.routing;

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

/** Quy trình công đoạn của tenant hiện tại. Gọi trong transaction của service. */
interface RoutingRepository extends JpaRepository<Routing, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa công đoạn phải đổi {@code ETag} của quy trình). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from Routing r where r.id = :id")
    Optional<Routing> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Routing r where r.id = :id")
    Optional<Routing> findForUpdate(@Param("id") UUID id);

    @Query("select coalesce(max(r.versionNo), 0) from Routing r where r.itemId = :itemId")
    int lastVersionNo(@Param("itemId") UUID itemId);

    boolean existsByItemIdAndStatus(UUID itemId, VersionStatus status);

    boolean existsByItemIdAndStatusAndEffectiveFrom(UUID itemId, VersionStatus status, LocalDate effectiveFrom);

    Optional<Routing> findFirstByItemIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UUID itemId, VersionStatus status, LocalDate onDate);

    Page<Routing> findByItemId(UUID itemId, Pageable pageable);

    Page<Routing> findByStatus(VersionStatus status, Pageable pageable);

    Page<Routing> findByItemIdAndStatus(UUID itemId, VersionStatus status, Pageable pageable);
}
