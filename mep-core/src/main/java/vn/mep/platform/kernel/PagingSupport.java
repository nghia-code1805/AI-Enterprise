package vn.mep.platform.kernel;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Phần dùng chung của {@link PageQuery} và {@link CursorQuery}: đọc {@code size} và mã hóa/giải mã cursor. Chỉ trong gói
 * {@code kernel}, không phải API công khai: nơi khác chỉ thấy {@code PageQuery}, {@code CursorQuery} và
 * {@code CursorPage}, nên dạng cursor đổi được mà không ảnh hưởng ai (client coi cursor là chuỗi mờ đục).
 */
final class PagingSupport {

    /** Độ dài của 16 byte UUID khi mã hóa base64url không padding: ceil(16 * 8 / 6). */
    private static final int CURSOR_LENGTH = 22;

    private static final String INVALID_PAGING = "Tham số phân trang không hợp lệ.";

    private PagingSupport() {}

    /**
     * {@code size} từ chuỗi của request: vắng hoặc rỗng thì {@link PageQuery#DEFAULT_SIZE}; ngoài khoảng 1 đến
     * {@link PageQuery#MAX_SIZE} hay không phải số nguyên thì ghi một lỗi field {@code size} vào {@code violations}
     * (không tự kẹp về biên: kẹp âm thầm làm giao diện tưởng đã lấy đủ).
     */
    static int parseSize(@Nullable String raw, List<FieldViolation> violations) {
        return parseInt(
                raw,
                PageQuery.DEFAULT_SIZE,
                1,
                PageQuery.MAX_SIZE,
                new FieldViolation("size", "phải là số nguyên từ 1 đến " + PageQuery.MAX_SIZE),
                violations);
    }

    /**
     * Số nguyên thập phân không dấu trong khoảng {@code [min, max]}; vắng hoặc rỗng thì {@code fallback}. Chỉ nhận chữ
     * số ASCII (không dấu {@code +}, không khoảng trắng giữa, không số thực); sai thì ghi {@code violation} và trả
     * {@code fallback} để người gọi gom được mọi lỗi một lượt.
     */
    static int parseInt(
            @Nullable String raw,
            int fallback,
            int min,
            int max,
            FieldViolation violation,
            List<FieldViolation> violations) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String digits = raw.strip();
        if (!isAsciiDigits(digits)) {
            violations.add(violation);
            return fallback;
        }
        try {
            int value = Integer.parseInt(digits);
            if (value < min || value > max) {
                violations.add(violation);
                return fallback;
            }
            return value;
        } catch (NumberFormatException overflow) {
            violations.add(violation);
            return fallback;
        }
    }

    /** Ném lỗi 400 {@code INVALID_PARAMETER} kèm các lỗi field nếu có; không có lỗi thì không làm gì. */
    static void failIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.INVALID_PARAMETER, INVALID_PAGING, violations);
        }
    }

    /** Cursor của {@code id}: base64url không padding của 16 byte (UUID theo thứ tự byte của RFC 9562), 22 ký tự. */
    static String encodeCursor(UUID id) {
        byte[] bytes = ByteBuffer.allocate(16)
                .putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits())
                .array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Giải mã cursor về {@code id}; {@code null} nếu chuỗi không phải một cursor do {@link #encodeCursor} sinh ra: độ
     * dài khác 22, ký tự ngoài bảng base64url, hoặc bit thừa ở ký tự cuối khác 0 (cùng một id chỉ có đúng một cursor,
     * nên cursor sửa tay không âm thầm trỏ về cùng vị trí).
     */
    static @Nullable UUID decodeCursor(String cursor) {
        if (cursor.length() != CURSOR_LENGTH) {
            return null;
        }
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(cursor);
        } catch (IllegalArgumentException notBase64) {
            return null;
        }
        if (bytes.length != 16) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        UUID id = new UUID(buffer.getLong(), buffer.getLong());
        return encodeCursor(id).equals(cursor) ? id : null;
    }

    private static boolean isAsciiDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return !value.isEmpty();
    }
}
