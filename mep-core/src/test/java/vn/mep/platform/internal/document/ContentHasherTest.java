package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.json.PlatformJson;

/**
 * {@link ContentHasher}: SHA-256 của JSON chuẩn tắc (mục 12.2). Ba mã băm mẫu bị ghim cố định: đổi cấu hình của
 * {@code PlatformJson} (khóa, số, ngày) làm mã của chứng từ đã ghi sổ không còn tái lập được, và test này là chỗ báo trước. JSON
 * chuẩn tắc của mẫu: {@code {"amount":"1500000","code":"SD-1","lines":[{"lineNo":1,"quantity":"2.5000"}]}}. Unit test thuần.
 */
class ContentHasherTest {

    private static final String HASH_OF_SAMPLE = "9021c4b58a30bcb3d264aa02f704b8dfacaa6434f80d549bb6d836ff461744cf";
    private static final String HASH_OF_CHANGED_AMOUNT =
            "83595bab71fd2ade1b3c20621f9d138b124f7260b479a804796c3ba713f6ee6f";

    private final ContentHasher hasher = new ContentHasher(new PlatformJson());

    @Test
    void knownContentHasToTheKnownHash() {
        assertThat(hasher.sha256Hex(sample("1500000"))).isEqualTo(HASH_OF_SAMPLE);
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
