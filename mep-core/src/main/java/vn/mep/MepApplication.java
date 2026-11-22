package vn.mep;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Điểm khởi động lõi MEP. Cùng một JAR chạy hai vai trò theo profile:
 * <ul>
 *   <li>{@code api} (mặc định): REST, nhập và duyệt chứng từ; chạy Flyway migration;</li>
 *   <li>{@code worker}: hạch toán từ outbox, MRP, giá thành, tính lương, job cuối kỳ, gửi việc sang integration-gateway.</li>
 * </ul>
 * Mỗi gói con trực tiếp của {@code vn.mep} là một module Spring Modulith (xem CLAUDE.md).
 */
@SpringBootApplication
public class MepApplication {

    public static void main(String[] args) {
        SpringApplication.run(MepApplication.class, args);
    }
}
