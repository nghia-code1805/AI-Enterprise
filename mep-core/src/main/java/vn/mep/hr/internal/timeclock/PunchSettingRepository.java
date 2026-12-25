package vn.mep.hr.internal.timeclock;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Gọi trong transaction của service, dưới RLS của tenant hiện tại. */
interface PunchSettingRepository extends JpaRepository<PunchSetting, UUID> {

    @Query("select s from PunchSetting s")
    Optional<PunchSetting> findCurrent();
}
