package vn.mep.platform.kernel;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Một dòng dữ liệu của tệp nhập.
 *
 * @param rowNo số dòng trong tệp (tính từ 1, kể cả dòng tiêu đề): dòng dữ liệu đầu tiên là 2
 * @param cells giá trị theo tên cột, đã bỏ khoảng trắng hai đầu; ô trống không có khóa
 */
public record ImportRecord(int rowNo, Map<String, String> cells) {

    public ImportRecord {
        cells = Map.copyOf(cells);
    }

    /** Giá trị của cột, hoặc {@code null} khi ô trống. */
    public @Nullable String get(String column) {
        return cells.get(column);
    }
}
