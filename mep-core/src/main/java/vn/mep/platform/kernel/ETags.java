package vn.mep.platform.kernel;

import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * {@code ETag} mạnh theo {@code version} của thực thể (khóa lạc quan) và đọc header {@code If-Match} (ADR 0014).
 * <p>
 * Luồng sửa một bản ghi: {@code GET} trả {@code ETag: "3"}; giao diện gửi lại {@code If-Match: "3"} khi {@code PUT}. Controller
 * gọi {@link #parseIfMatch} để lấy phiên bản mong đợi (nhận header bằng {@code required = false} để thiếu header ra 428,
 * không ra 400 của Spring MVC); service nạp bản ghi rồi gọi {@link #requireVersion}, sửa và {@code saveAndFlush} để
 * {@code version} trả về là bản đã ghi. Hai lớp chặn cùng một lỗi: {@code requireVersion} bắt người đọc bản cũ từ trước,
 * còn {@code @Version} lúc flush bắt hai người cùng nạp bản hiện tại rồi cùng sửa (Hibernate ném
 * {@code ObjectOptimisticLockingFailureException}, tầng web cũng đổi thành 409 {@code MEP-API-CONFLICT}).
 * <p>
 * Chỉ nhận đúng một giá trị dạng {@code "<số không âm>"} (nháy kép, không số 0 đứng đầu) hoặc dạng yếu
 * {@code W/"<số không âm>"}: proxy nén (nginx gzip, Cloudflare) đổi ETag mạnh {@code "3"} thành {@code W/"3"}, và vì lõi
 * chỉ phát ETag là số {@code version} nên dạng yếu vẫn xác định đúng phiên bản, được nhận như {@code "3"} (lệch so với
 * plan ban đầu của M4, ghi ở ADR 0014). {@code *}, danh sách, số không nháy và {@code W/} không kèm giá trị trong nháy
 * kép đều bị từ chối.
 */
public final class ETags {

    /** Tên header điều kiện của thao tác sửa; cũng là tên field trong {@code errors[]} khi sai dạng. */
    public static final String IF_MATCH_HEADER = "If-Match";

    private static final Pattern STRONG_VERSION = Pattern.compile("\"(0|[1-9][0-9]*)\"");

    /** Dấu hiệu ETag yếu (RFC 9110, mục 8.8.3): đúng hai ký tự {@code W/}, phân biệt hoa thường. */
    private static final String WEAK_PREFIX = "W/";

    private ETags() {}

    /** ETag mạnh của một phiên bản: {@code 3} thành {@code "3"} (có nháy kép). */
    public static String of(long version) {
        return "\"" + version + "\"";
    }

    /**
     * ETag của thực thể theo {@code version} hiện tại.
     *
     * @throws IllegalStateException khi thực thể chưa lưu nên chưa có {@code version}
     */
    public static String of(BaseEntity entity) {
        return of(versionOf(entity));
    }

    /**
     * Phiên bản mà client mong đợi, đọc từ giá trị header {@code If-Match}.
     *
     * @param ifMatch giá trị header; {@code null} hoặc rỗng khi client không gửi
     * @throws BusinessException {@code PRECONDITION_REQUIRED} (428) khi thiếu header; {@code INVALID_PARAMETER} (400) với
     *     field {@code If-Match} khi không đúng dạng {@code "<số không âm>"} hay {@code W/"<số không âm>"}
     */
    public static long parseIfMatch(@Nullable String ifMatch) {
        String value = ifMatch == null ? "" : ifMatch.strip();
        if (value.isEmpty()) {
            throw new BusinessException(
                    CommonErrorCode.PRECONDITION_REQUIRED,
                    "Thiếu header If-Match: gửi kèm phiên bản dữ liệu đã đọc, là giá trị ETag của lần đọc trước (ví dụ \"3\")",
                    List.of(new FieldViolation(IF_MATCH_HEADER, "Bắt buộc có khi sửa dữ liệu")));
        }
        String quoted = value.startsWith(WEAK_PREFIX) ? value.substring(WEAK_PREFIX.length()) : value;
        if (STRONG_VERSION.matcher(quoted).matches()) {
            try {
                return Long.parseLong(quoted.substring(1, quoted.length() - 1));
            } catch (NumberFormatException tooLarge) {
                // Chỉ gồm chữ số nhưng vượt phạm vi long: cũng là sai dạng, rơi xuống lỗi chung bên dưới.
            }
        }
        throw new BusinessException(
                CommonErrorCode.INVALID_PARAMETER,
                "If-Match phải là đúng một phiên bản trong nháy kép, ví dụ \"3\" (dạng yếu W/\"3\" cũng được; không nhận *, danh sách hay số không nháy)",
                List.of(new FieldViolation(IF_MATCH_HEADER, "Phải có dạng \"<số phiên bản>\", ví dụ \"3\"")));
    }

    /**
     * Bảo đảm bản ghi vẫn ở phiên bản mà client đã đọc.
     *
     * @throws BusinessException {@code CONFLICT} (409) khi {@code version} hiện tại của bản ghi khác {@code expectedVersion}
     * @throws IllegalStateException khi thực thể chưa lưu nên chưa có {@code version}
     */
    public static void requireVersion(BaseEntity entity, long expectedVersion) {
        long current = versionOf(entity);
        if (current != expectedVersion) {
            throw new BusinessException(
                    CommonErrorCode.CONFLICT,
                    "Dữ liệu đã được người khác sửa sau lần bạn đọc (bạn gửi " + of(expectedVersion) + ", hiện là "
                            + of(current) + "). Hãy tải lại rồi sửa tiếp");
        }
    }

    private static long versionOf(BaseEntity entity) {
        Long version = entity.getVersion();
        if (version == null) {
            throw new IllegalStateException("Thực thể chưa được lưu nên chưa có version để làm ETag.");
        }
        return version;
    }
}
