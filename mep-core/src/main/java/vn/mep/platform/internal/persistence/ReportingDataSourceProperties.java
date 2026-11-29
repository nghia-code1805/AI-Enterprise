package vn.mep.platform.internal.persistence;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Kết nối chỉ đọc của {@code reporting} (khóa {@code mep.reporting.datasource.*} trong {@code application.yml}): địa chỉ
 * mặc định trùng địa chỉ database chính, tài khoản mặc định {@code mep_readonly} (mật khẩu trùng tên chỉ dành cho dev/test).
 * Môi trường thật trỏ {@code url} sang bản sao đọc (biến {@code MEP_REPORTING_DB_URL}) và đặt tài khoản riêng.
 *
 * @param url JDBC URL của database đọc
 * @param username role kết nối; {@code DatabaseRoleGuard} từ chối khởi động nếu là superuser hoặc {@code BYPASSRLS}
 * @param password mật khẩu của role đó
 * @param maximumPoolSize số kết nối tối đa của pool đọc (mặc định 5: báo cáo ít kết nối, mỗi truy vấn có thể nặng)
 */
@ConfigurationProperties("mep.reporting.datasource")
record ReportingDataSourceProperties(
        String url,
        String username,
        String password,
        @DefaultValue("5") int maximumPoolSize) {

    ReportingDataSourceProperties {
        // Kiểm null tường minh: giá trị đến từ cấu hình ngoài, thiếu khóa thì phải báo đúng tên khóa.
        requireText(url, "mep.reporting.datasource.url");
        requireText(username, "mep.reporting.datasource.username");
        requireText(password, "mep.reporting.datasource.password");
        if (maximumPoolSize < 1) {
            throw new IllegalArgumentException(
                    "mep.reporting.datasource.maximum-pool-size phải lớn hơn 0 (nhận được: " + maximumPoolSize + ")");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " phải được khai báo (nhận được: rỗng)");
        }
    }
}
