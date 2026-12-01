package vn.mep.platform;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;

/**
 * Hàm hỗ trợ của {@link OpenApiDocumentIT}: liệt kê chỗ khác nhau giữa hai tài liệu OpenAPI bằng JSON pointer (RFC
 * 6901) thay vì chỉ báo "lệch", để người sửa thấy ngay điểm nào của API đổi mà không phải so hai file hàng nghìn dòng.
 */
final class OpenApiDiff {

    private static final String CORE_PATH_PREFIX_OF_TESTS = "/api/test";

    private OpenApiDiff() {}

    /**
     * JSON pointer của các nút khác nhau (khác giá trị, chỉ có ở một bên), theo thứ tự ổn định (khóa đối tượng theo bảng
     * chữ cái, mảng theo chỉ số), tối đa {@code limit} phần tử. Nút khác kiểu được báo ở chính nó, không đi sâu.
     */
    static List<String> differences(JsonNode expected, JsonNode actual, int limit) {
        List<String> found = new ArrayList<>();
        collect("", expected, actual, limit, found);
        return found;
    }

    /** Đường dẫn trong {@code paths} thuộc lớp mẫu của test ({@code /api/test/**}), không bao giờ được vào tài liệu. */
    static List<String> nonCorePaths(JsonNode document) {
        List<String> result = new ArrayList<>();
        document.path("paths").propertyNames().forEach(path -> {
            if (path.equals(CORE_PATH_PREFIX_OF_TESTS) || path.startsWith(CORE_PATH_PREFIX_OF_TESTS + "/")) {
                result.add(path);
            }
        });
        return result;
    }

    private static void collect(String pointer, JsonNode expected, JsonNode actual, int limit, List<String> found) {
        if (found.size() >= limit) {
            return;
        }
        if (expected.isObject() && actual.isObject()) {
            TreeSet<String> names = new TreeSet<>();
            expected.propertyNames().forEach(names::add);
            actual.propertyNames().forEach(names::add);
            for (String name : names) {
                String child = pointer + "/" + escape(name);
                if (!expected.has(name) || !actual.has(name)) {
                    add(child, limit, found);
                } else {
                    collect(child, expected.get(name), actual.get(name), limit, found);
                }
            }
        } else if (expected.isArray() && actual.isArray()) {
            int size = Math.max(expected.size(), actual.size());
            for (int index = 0; index < size; index++) {
                String child = pointer + "/" + index;
                if (index >= expected.size() || index >= actual.size()) {
                    add(child, limit, found);
                } else {
                    collect(child, expected.get(index), actual.get(index), limit, found);
                }
            }
        } else if (!expected.equals(actual)) {
            add(pointer.isEmpty() ? "/" : pointer, limit, found);
        }
    }

    private static void add(String pointer, int limit, List<String> found) {
        if (found.size() < limit) {
            found.add(pointer);
        }
    }

    private static String escape(String token) {
        return token.replace("~", "~0").replace("/", "~1");
    }
}
