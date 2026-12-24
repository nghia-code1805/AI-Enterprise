package vn.mep.hr.internal.calendar;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Gọi trong transaction của service, dưới RLS của tenant hiện tại. */
interface PayrollSettingRepository extends JpaRepository<PayrollSetting, UUID> {

    @Query("select s from PayrollSetting s")
    Optional<PayrollSetting> findCurrent();
}
