package vn.mep.platform.internal.security;

import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Đọc một claim của token thành UUID đúng dạng chuẩn, dùng chung cho {@code tenant_id} và {@code sub}. */
final class UuidClaim {

    /**
     * Dạng UUID chuẩn 8-4-4-4-12. {@link UUID#fromString} tự nó nhận cả dạng cụt như {@code 1-1-1-1-1}, nên kiểm
     * mẫu trước để claim lạ không lọt thành một UUID khác với chuỗi trong token.
     */
    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private UuidClaim() {}

    /** UUID của claim, hoặc {@code null} khi claim thiếu, không phải chuỗi hay sai dạng. */
    static @Nullable UUID parse(@Nullable Object claim) {
        if (claim instanceof String text && UUID_FORMAT.matcher(text).matches()) {
            return UUID.fromString(text);
        }
        return null;
    }
}
