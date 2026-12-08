package vn.mep.platform.internal.setting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Một cài đặt của tenant, ánh xạ {@code plt.tenant_setting}; thay đổi vào nhật ký thay đổi. */
@Entity
@Table(schema = "plt", name = "tenant_setting")
@AuditTrail
public class TenantSetting extends TenantEntity {

    @Column(name = "setting_key", nullable = false, length = 100)
    private String settingKey;

    @Column(name = "setting_value", nullable = false, length = 500)
    private String settingValue;

    /** Dành cho JPA. */
    protected TenantSetting() {
        this.settingKey = "";
        this.settingValue = "";
    }

    public TenantSetting(TenantSettingKey key, String value) {
        this.settingKey = key.key();
        this.settingValue = Objects.requireNonNull(value, "value");
    }

    public String getSettingKey() {
        return settingKey;
    }

    public String getSettingValue() {
        return settingValue;
    }

    public void changeValue(String newValue) {
        this.settingValue = Objects.requireNonNull(newValue, "newValue");
    }
}
