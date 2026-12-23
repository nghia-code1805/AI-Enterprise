package vn.mep.manufacturing.internal.setting;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface ProductionSettingRepository extends JpaRepository<ProductionSetting, UUID> {

    @Query("select s from ProductionSetting s")
    Optional<ProductionSetting> findCurrent();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ProductionSetting s")
    Optional<ProductionSetting> findForUpdate();
}
