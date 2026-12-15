package vn.mep.accounting.internal.posting;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Đường dẫn trường của quy tắc hạch toán (ADR 0033, mục 3): các tên ghép bằng dấu chấm, tối đa bốn cấp, không phép tính hay hàm.
 * Đường dẫn bắt đầu bằng {@value #LINE_PREFIX} đọc trong phần tử đang lặp ({@code foreach_field}); còn lại đọc từ gốc sự kiện.
 */
final class FieldPaths {

    static final String LINE_PREFIX = "line.";

    static final Pattern PATH = Pattern.compile("^[a-zA-Z][a-zA-Z0-9]*(\\.[a-zA-Z][a-zA-Z0-9]*){0,3}$");

    private FieldPaths() {}

    static boolean isValid(@Nullable String path) {
        return path != null && path.length() <= 100 && PATH.matcher(path).matches();
    }

    static boolean readsLine(String path) {
        return path.startsWith(LINE_PREFIX);
    }

    /**
     * Giá trị ở đường dẫn, hoặc {@code null} nếu thiếu hay là {@code null} của JSON.
     *
     * @param root gốc nội dung sự kiện
     * @param line phần tử đang lặp, {@code null} khi dòng quy tắc không lặp
     */
    /**
     * Trường có mặt trong sự kiện hay không, kể cả khi giá trị là {@code null}: một bậc giữa đường là {@code null} cũng tính là
     * có (đối tượng trống). Dùng để phân biệt "trống" với "gõ sai tên trường" (ADR 0034).
     */
    static boolean isPresent(JsonNode root, @Nullable JsonNode line, String path) {
        JsonNode node;
        String rest;
        if (readsLine(path)) {
            if (line == null) {
                return false;
            }
            node = line;
            rest = path.substring(LINE_PREFIX.length());
        } else {
            node = root;
            rest = path;
        }
        for (String segment : rest.split("\\.")) {
            if (node.isNull()) {
                return true;
            }
            if (!node.isObject()) {
                return false;
            }
            JsonNode next = node.get(segment);
            if (next == null || next.isMissingNode()) {
                return false;
            }
            node = next;
        }
        return true;
    }

    static @Nullable JsonNode resolve(JsonNode root, @Nullable JsonNode line, String path) {
        JsonNode node;
        String rest;
        if (readsLine(path)) {
            if (line == null) {
                return null;
            }
            node = line;
            rest = path.substring(LINE_PREFIX.length());
        } else {
            node = root;
            rest = path;
        }
        for (String segment : rest.split("\\.")) {
            if (node == null || !node.isObject()) {
                return null;
            }
            node = node.get(segment);
        }
        return node == null || node.isNull() || node.isMissingNode() ? null : node;
    }
}
