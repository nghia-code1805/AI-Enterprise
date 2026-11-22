package vn.mep.integration;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * integration-gateway: service nhỏ nằm ngoài lõi, nói chuyện với hệ thống bên ngoài
 * (hóa đơn điện tử, ngân hàng, BHXH, máy chấm công).
 * <p>
 * Nhận việc từ core-worker qua HTTP kèm khóa idempotency; giữ chứng thư số, retry có giãn cách,
 * giới hạn tốc độ. Gateway KHÔNG tự ghi sổ sách: kết quả luôn gửi về qua API của lõi
 * (docs/spec/09-kien-truc.md, mục 9.2 và 9.4).
 */
@SpringBootApplication
public class IntegrationGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(IntegrationGatewayApplication.class, args);
    }
}
