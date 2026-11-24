package vn.mep.platform.internal.json;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phần quy ước JSON mà <b>mọi</b> mapper của lõi dùng chung (ADR 0014): mapper của API ({@code JacksonConfiguration}) và mapper
 * của payload sự kiện ({@link PlatformJson}). Gom vào một hàm để hai nơi không lệch nhau: tiền và ngày trong sự kiện phải
 * có cùng dạng với trên API, nếu không handler đọc một con số khác với con số người dùng thấy.
 * <ul>
 *   <li><b>{@code BigDecimal} ghi thành chuỗi dạng thường</b> ({@code "1000"}, {@code "0.10"}), không bao giờ ở ký pháp
 *       khoa học: số JSON bị JavaScript đọc thành {@code double} và mất chính xác từ khoảng 2^53. Đọc thì nhận cả chuỗi
 *       lẫn số JSON mà vẫn chính xác (Jackson dựng {@code BigDecimal} từ văn bản của token, không đi qua
 *       {@code double}).</li>
 *   <li><b>Số thực không khai kiểu</b> (trong {@code Map}, {@code Object}) đọc thành {@code BigDecimal}, không phải
 *       {@code Double}.</li>
 *   <li><b>Ngày giờ theo ISO-8601</b> ({@code "2026-11-23T03:04:05Z"}, {@code "2026-11-23"}), không phải timestamp
 *       số.</li>
 * </ul>
 * Chỗ khác nhau giữa hai mapper (field lạ khi đọc, thứ tự khóa, thụt dòng) do từng mapper tự đặt, không nằm ở đây.
 */
public final class JsonConventions {

    private JsonConventions() {}

    /** Áp quy ước số và ngày lên {@code builder} và trả lại chính nó để nối tiếp cấu hình riêng. */
    public static JsonMapper.Builder applyNumberAndDateConventions(JsonMapper.Builder builder) {
        return builder.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                // BigDecimal là chuỗi ở mọi nơi (đọc vẫn nhận cả số); cờ bên dưới làm chuỗi ở dạng thường.
                .withConfigOverride(
                        BigDecimal.class,
                        override -> override.setFormat(JsonFormat.Value.forShape(JsonFormat.Shape.STRING)))
                .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS);
    }
}
