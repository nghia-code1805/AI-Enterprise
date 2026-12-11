package vn.mep.platform.kernel;

import java.util.Objects;

/**
 * Một lỗi của một dòng trong tệp nhập.
 *
 * @param rowNo   số dòng trong tệp (cùng quy ước {@link ImportRecord#rowNo()})
 * @param column  tên cột lỗi; rỗng khi lỗi của cả dòng
 * @param message câu tiếng Việt hiển thị được cho người dùng
 */
public record ImportIssue(int rowNo, String column, String message) {

    public ImportIssue {
        Objects.requireNonNull(column, "column");
        Objects.requireNonNull(message, "message");
    }
}
