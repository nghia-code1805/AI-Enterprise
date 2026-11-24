package vn.mep.platform.internal.json;

import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mapper JSON của payload sự kiện outbox (ADR 0017), tách khỏi {@code JsonMapper} của web. Cùng quy ước số và ngày với
 * API ({@link JsonConventions}) nhưng khác ở ba điểm, vì payload nằm trong hàng đợi lâu hơn một request:
 * <ul>
 *   <li><b>Đọc khoan dung:</b> field lạ bị bỏ qua. Sự kiện ghi hôm qua có thể được đọc hôm nay bởi bản code mà lớp payload
 *       đã thêm hay bớt field (triển khai cuốn chiếu: bản api mới ghi, bản worker cũ đọc); từ chối field lạ ở đây làm
 *       sự kiện cũ kẹt vĩnh viễn. Ngược với web, nơi field lạ là lỗi của client.</li>
 *   <li><b>Khóa sắp theo chữ cái</b> (thuộc tính của record/bean và khóa của {@code Map}): cùng một giá trị luôn ra cùng
 *       một chuỗi, nên so sánh, băm và kiểm cỡ payload không phụ thuộc thứ tự khai báo field.</li>
 *   <li><b>Gọn:</b> không thụt dòng, vì chuỗi này nằm trong cột {@code jsonb} và bị giới hạn 65536 byte.</li>
 * </ul>
 * Lỗi đọc/ghi là {@code tools.jackson.core.JacksonException} (ngoại lệ không kiểm tra): người gọi coi như payload hỏng.
 * Lớp an toàn khi dùng từ nhiều luồng ({@code JsonMapper} bất biến sau khi dựng).
 */
@Component
public class PlatformJson {

    private final JsonMapper mapper;

    public PlatformJson() {
        this.mapper = JsonConventions.applyNumberAndDateConventions(JsonMapper.builder())
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                // Mặc định thuộc tính của hàm khởi tạo (mọi thuộc tính của record) đứng trước và giữ thứ tự khai báo.
                .disable(MapperFeature.SORT_CREATOR_PROPERTIES_FIRST)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .disable(SerializationFeature.INDENT_OUTPUT)
                .build();
    }

    /** Ghi {@code value} thành chuỗi JSON gọn, khóa theo chữ cái. */
    public String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    /** Đọc chuỗi JSON thành {@code type}; field lạ bị bỏ qua. */
    public <T> T read(String json, Class<T> type) {
        return mapper.readValue(json, type);
    }
}
