package vn.mep.hr.internal.paycomponent;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Phiên bản khoản lương của tenant hiện tại. Gọi trong transaction của service. */
interface PayComponentVersionRepository extends JpaRepository<PayComponentVersion, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from PayComponentVersion v where v.id = :id and v.componentId = :componentId")
    Optional<PayComponentVersion> findForUpdate(@Param("componentId") UUID componentId, @Param("id") UUID id);

    List<PayComponentVersion> findByComponentIdOrderByVersionNoDesc(UUID componentId);

    @Query("select coalesce(max(v.versionNo), 0) from PayComponentVersion v where v.componentId = :componentId")
    int lastVersionNo(@Param("componentId") UUID componentId);

    @Query(
            "select v from PayComponentVersion v where v.status = vn.mep.hr.internal.paycomponent.PayVersionStatus.ACTIVE")
    List<PayComponentVersion> active();
}
