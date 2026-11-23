package vn.mep.platform.internal.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;

/**
 * Quy ước JSON của mọi API trong lõi (ADR 0014), đặt bằng code chứ không bằng {@code spring.jackson.*} trong yml:
 * test dựng đúng customizer này nên kiểm được cấu hình thật, và không ai tắt nhầm một quy ước bằng biến môi trường.
 * Spring MVC dùng chung {@code JsonMapper} mà Spring Boot dựng từ customizer này.
 * <ul>
 *   <li><b>{@code BigDecimal} ghi thành chuỗi dạng thường</b> ({@code "1000"}, {@code "0.10"}), không bao giờ ở ký
 *       pháp khoa học. Số JSON bị JavaScript đọc thành {@code double} và mất chính xác từ khoảng 2^53, không chấp
 *       nhận được với tiền và số lượng. Đọc thì nhận cả chuỗi lẫn số JSON mà vẫn chính xác: Jackson dựng
 *       {@code BigDecimal} từ văn bản của token chứ không đi qua {@code double}.</li>
 *   <li><b>Số thực không khai kiểu</b> (trong {@code Map}, {@code Object}) đọc thành {@code BigDecimal}, không phải
 *       {@code Double}.</li>
 *   <li><b>Field lạ trong body bị từ chối</b> ({@code UnrecognizedPropertyException}), kể cả {@code tenantId}:
 *       tenant chỉ đến từ token, nên body mang tenant là lỗi của client chứ không phải tham số để lặng lẽ bỏ qua.</li>
 *   <li><b>Ngày giờ theo ISO-8601</b> ({@code "2026-11-23T03:04:05Z"}, {@code "2026-11-23"}), không phải timestamp
 *       số.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class JacksonConfiguration {

    @Bean
    JsonMapperBuilderCustomizer mepJsonConventions() {
        return builder -> builder
                // Spring Boot mặc định tắt cờ này; MEP bật để body sai tên field báo lỗi thay vì mất dữ liệu.
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                // BigDecimal là chuỗi ở mọi nơi (đọc vẫn nhận cả số); cờ bên dưới làm chuỗi ở dạng thường.
                .withConfigOverride(
                        BigDecimal.class,
                        override -> override.setFormat(JsonFormat.Value.forShape(JsonFormat.Shape.STRING)))
                .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS);
    }
}
