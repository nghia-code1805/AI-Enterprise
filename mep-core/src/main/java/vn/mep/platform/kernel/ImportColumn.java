package vn.mep.platform.kernel;

import java.util.Objects;

/**
 * Một cột của mẫu nhập.
 *
 * @param name        tên cột, cũng là tiêu đề trong tệp (chữ thường, số, gạch dưới)
 * @param required    bắt buộc có giá trị
 * @param description giải thích ngắn tiếng Việt ghi ở dòng chú thích của mẫu
 * @param example     giá trị mẫu ở dòng ví dụ của mẫu
 */
public record ImportColumn(String name, boolean required, String description, String example) {

    public ImportColumn {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(example, "example");
    }
}
