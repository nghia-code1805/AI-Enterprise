package vn.mep.purchasing.internal.setting;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface PurchasingSettingRepository extends JpaRepository<PurchasingSetting, UUID> {

    @Query("select s from PurchasingSetting s")
    Optional<PurchasingSetting> findCurrent();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from PurchasingSetting s")
    Optional<PurchasingSetting> findForUpdate();
}
