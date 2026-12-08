package vn.mep.platform.internal.setting;

import java.util.Arrays;
import java.util.Optional;

/** Khóa cài đặt tenant do code định nghĩa; mỗi khóa có giá trị mặc định khi tenant chưa đặt. */
public enum TenantSettingKey {

    /** Cho phép Giám đốc duyệt chứng từ bằng ngoại lệ tách nhiệm (ADR 0022). Mặc định tắt. */
    SEPARATION_DIRECTOR_EXCEPTION_ENABLED(
            "separation.director-exception.enabled",
            "false",
            "Cho phép Giám đốc duyệt chứng từ mà mình đã sửa, trình hoặc trả về, kèm lý do; mọi lần dùng lên báo cáo hậu kiểm");

    private final String key;
    private final String defaultValue;
    private final String description;

    TenantSettingKey(String key, String defaultValue, String description) {
        this.key = key;
        this.defaultValue = defaultValue;
        this.description = description;
    }

    /** Khóa lưu ở {@code plt.tenant_setting.setting_key}. */
    public String key() {
        return key;
    }

    public String defaultValue() {
        return defaultValue;
    }

    public String description() {
        return description;
    }

    /** Khóa theo chuỗi lưu ở database hoặc gửi lên từ API; rỗng khi không có khóa nào như vậy. */
    public static Optional<TenantSettingKey> ofKey(String key) {
        return Arrays.stream(values()).filter(k -> k.key.equals(key)).findFirst();
    }

    /** Giá trị có hợp lệ cho khóa này không: mọi khóa hiện có là công tắc {@code true}/{@code false}. */
    public boolean accepts(String value) {
        return value.equals("true") || value.equals("false");
    }
}
