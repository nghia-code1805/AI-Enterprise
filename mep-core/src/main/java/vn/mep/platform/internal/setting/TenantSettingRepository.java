package vn.mep.platform.internal.setting;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Cài đặt của tenant hiện tại. Gọi trong transaction của service (phương thức khai báo thêm không tự mở transaction). */
public interface TenantSettingRepository extends JpaRepository<TenantSetting, UUID> {

    Optional<TenantSetting> findBySettingKey(String settingKey);
}
