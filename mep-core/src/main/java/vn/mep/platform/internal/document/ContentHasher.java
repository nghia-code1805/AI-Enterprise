package vn.mep.platform.internal.document;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.json.PlatformJson;

/**
 * Mã băm nội dung chứng từ lúc ghi sổ (mục 12.2): SHA-256 của JSON chuẩn tắc của {@link PlatformJson} (khóa sắp theo chữ cái,
 * không khoảng trắng, {@code BigDecimal} là chuỗi dạng thường, ngày ISO-8601), ra 64 ký tự hex thường. Cùng nội dung luôn
 * ra cùng mã bất kể thứ tự khai báo field hay thứ tự khóa của {@code Map}; đổi một chữ số tiền là ra mã khác.
 * <p>
 * Lưu ý khi đổi {@link PlatformJson}: thêm cấu hình làm đổi dạng JSON chuẩn tắc sẽ làm mã băm của chứng từ đã ghi sổ không
 * còn tái lập được; {@code ContentHasherTest} ghim hai mã băm mẫu để chặn.
 */
@Component
class ContentHasher {

    private final PlatformJson json;

    ContentHasher(PlatformJson json) {
        this.json = json;
    }

    /** SHA-256 (64 ký tự hex thường) của JSON chuẩn tắc của {@code content}. */
    String sha256Hex(Object content) {
        byte[] canonical = json.write(content).getBytes(StandardCharsets.UTF_8);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (NoSuchAlgorithmException e) {
            // Mọi JVM đều có SHA-256 (java.security.MessageDigest bắt buộc phải hỗ trợ).
            throw new IllegalStateException("JVM không có SHA-256", e);
        }
    }
}
