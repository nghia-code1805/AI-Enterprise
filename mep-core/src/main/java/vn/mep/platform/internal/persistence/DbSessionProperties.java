package vn.mep.platform.internal.persistence;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Giá trị đặt cho mọi transaction (khóa {@code mep.db.*} trong {@code application.yml}):
 * <ul>
 *   <li>{@code lockTimeout}: chờ khóa dòng tối đa bao lâu ({@code lock_timeout}); quá thì lỗi thay vì chờ mãi;</li>
 *   <li>{@code statementTimeout}: một câu lệnh chạy tối đa bao lâu ({@code statement_timeout});</li>
 *   <li>{@code idleInTransactionTimeout}: transaction đã mở mà không gửi lệnh nào quá bao lâu thì PostgreSQL hủy phiên
 *       ({@code idle_in_transaction_session_timeout}), để một transaction bị bỏ treo không giữ khóa dòng và kết nối của
 *       pool mãi.</li>
 * </ul>
 * Profile {@code api} dùng 5 giây, 30 giây và 1 phút; profile {@code worker} nới ra 10 giây, 5 phút và 10 phút cho job
 * dài (job vừa chờ gateway hay tính toán trong ứng dụng giữa hai câu lệnh). Cả ba bắt buộc dương: trong PostgreSQL giá
 * trị 0 nghĩa là tắt timeout, và MEP không cho phép chờ vô hạn.
 */
@ConfigurationProperties("mep.db")
record DbSessionProperties(Duration lockTimeout, Duration statementTimeout, Duration idleInTransactionTimeout) {

    DbSessionProperties {
        requirePositive(lockTimeout, "mep.db.lock-timeout");
        requirePositive(statementTimeout, "mep.db.statement-timeout");
        requirePositive(idleInTransactionTimeout, "mep.db.idle-in-transaction-timeout");
    }

    private static void requirePositive(Duration value, String name) {
        // Kiểm null tường minh: giá trị đến từ cấu hình ngoài, thiếu khóa thì phải báo đúng tên khóa.
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " phải được khai báo và lớn hơn 0 (nhận được: " + value + ")");
        }
    }
}
