package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.json.PlatformJson;

/**
 * {@link ContentHasher}: SHA-256 của JSON chuẩn tắc (mục 12.2). Các mã băm mẫu bị ghim cố định: đổi cấu hình của
 * {@code PlatformJson} (khóa, số, ngày) làm mã của chứng từ đã ghi sổ không còn tái lập được, và test này là chỗ báo trước. JSON
 * chuẩn tắc của mẫu: {@code {"amount":"1500000","code":"SD-1","lines":[{"lineNo":1,"quantity":"2.5000"}]}}. Unit test thuần.
 */
class ContentHasherTest {

    private static final String HASH_OF_SAMPLE = "9021c4b58a30bcb3d264aa02f704b8dfacaa6434f80d549bb6d836ff461744cf";
    private static final String HASH_OF_CHANGED_AMOUNT =
            "83595bab71fd2ade1b3c20621f9d138b124f7260b479a804796c3ba713f6ee6f";

    /**
     * Mẫu thứ hai ghim cách ghi các kiểu mà mẫu đầu không có: {@code null} (ghi {@code null}, không bỏ khóa), {@code LocalDate}
     * (ISO-8601), {@code UUID} (chuỗi thường) và record lồng nhau (khóa sắp chữ cái, {@code BigDecimal} giữ scale). JSON chuẩn tắc
     * của nó, và mã băm là {@code sha256sum} của đúng chuỗi này (tính ngoài code, không lấy từ chính bộ băm):
     * <pre>
     * {"docDate":"2026-03-15","header":{"code":"PO-7","total":"0.50"},"note":null,"supplierId":"0193a000-0000-7000-8000-0000000000b1"}
     * </pre>
     */
    private static final String HASH_OF_MIXED_TYPES =
            "c1e452d1115e487ef4b742a56572223150ca374fdd94bfe2264a99f860ee1968";

    private static final String CANONICAL_JSON_OF_MIXED_TYPES =
            "{\"docDate\":\"2026-03-15\",\"header\":{\"code\":\"PO-7\",\"total\":\"0.50\"},\"note\":null,"
                    + "\"supplierId\":\"0193a000-0000-7000-8000-0000000000b1\"}";

    private final ContentHasher hasher = new ContentHasher(new PlatformJson());

    @Test
    void knownContentHasToTheKnownHash() {
        assertThat(hasher.sha256Hex(sample("1500000"))).isEqualTo(HASH_OF_SAMPLE);
    }

    @Test
    void nullDateUuidAndNestedRecordHaveTheKnownCanonicalJsonAndHash() {
        Map<String, Object> content = mixedTypes();

        assertThat(new PlatformJson().write(content)).isEqualTo(CANONICAL_JSON_OF_MIXED_TYPES);
        assertThat(hasher.sha256Hex(content)).isEqualTo(HASH_OF_MIXED_TYPES);
    }

    @Test
    void keyOrderDoesNotChangeTheHash() {
        Map<String, Object> reversed = new LinkedHashMap<>();
        reversed.put("lines", List.of(Map.of("quantity", new BigDecimal("2.5000"), "lineNo", 1)));
        reversed.put("code", "SD-1");
        reversed.put("amount", new BigDecimal("1500000"));

        assertThat(hasher.sha256Hex(reversed)).isEqualTo(HASH_OF_SAMPLE);
    }

    @Test
    void changingOneDigitOfTheAmountChangesTheHash() {
        assertThat(hasher.sha256Hex(sample("1500001"))).isEqualTo(HASH_OF_CHANGED_AMOUNT);
    }

    @Test
    void hashIsSixtyFourLowercaseHexCharacters() {
        assertThat(hasher.sha256Hex(Map.of("k", "v"))).matches("[0-9a-f]{64}");
    }

    /** Số lượng 2.5 và 2.5000 là hai chuỗi khác nhau: scale là một phần của nội dung đã ghi sổ. */
    @Test
    void decimalScaleIsPartOfTheContent() {
        Map<String, Object> scaleFour = Map.of("quantity", new BigDecimal("2.5000"));
        Map<String, Object> scaleOne = Map.of("quantity", new BigDecimal("2.5"));

        assertThat(hasher.sha256Hex(scaleFour)).isNotEqualTo(hasher.sha256Hex(scaleOne));
    }

    /** Bản ghi lồng của mẫu thứ hai (công khai để Jackson đọc được các accessor). */
    public record Header(String code, BigDecimal total) {}

    private static Map<String, Object> mixedTypes() {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("supplierId", UUID.fromString("0193a000-0000-7000-8000-0000000000b1"));
        content.put("note", null);
        content.put("header", new Header("PO-7", new BigDecimal("0.50")));
        content.put("docDate", LocalDate.of(2026, 3, 15));
        return content;
    }

    private static Map<String, Object> sample(String amount) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("code", "SD-1");
        content.put("amount", new BigDecimal(amount));
        content.put("lines", List.of(lineWith(new BigDecimal("2.5000"))));
        return content;
    }

    private static Map<String, Object> lineWith(BigDecimal quantity) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("lineNo", 1);
        line.put("quantity", quantity);
        return line;
    }
}
