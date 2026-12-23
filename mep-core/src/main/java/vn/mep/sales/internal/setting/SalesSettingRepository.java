package vn.mep.sales.internal.setting;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface SalesSettingRepository extends JpaRepository<SalesSetting, UUID> {

    @Query("select s from SalesSetting s")
    Optional<SalesSetting> findCurrent();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SalesSetting s")
    Optional<SalesSetting> findForUpdate();
}
