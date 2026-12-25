package vn.mep.platform.kernel;

import java.util.List;
import java.util.OptionalInt;

/**
 * Một loại danh mục nhập hàng loạt (ADR 0030, mục 11 đặc tả): {@code platform} giữ lô, vùng tạm và API; module làm chủ dữ liệu
 * (hiện là {@code masterdata}) cài interface này để nói tệp có những cột nào, kiểm từng dòng và ghi chính thức. Đảo phụ thuộc
 * như {@link OrgUnitDirectory}: {@code platform} không biết khách hàng hay mặt hàng là gì.
 * <p>
 * Cả {@link #validate} và {@link #commit} gọi trong transaction của {@code platform} dưới tenant của người dùng; bản cài tự gắn
 * {@code @PreAuthorize} bằng quyền tạo của loại danh mục (nên người chỉ có quyền nhập mà không có quyền tạo thì bị từ chối).
 * {@link #commit} ghi qua service của chính module (kiểm lại mọi quy tắc nghiệp vụ như tạo tay) và ném
 * {@link BusinessException} ở dòng đầu tiên hỏng: cả lô rollback.
 */
public interface ImportTarget {

    /** Mã loại, khớp {@code plt.import_batch.kind}: chữ hoa, số, gạch dưới. */
    String kind();

    /** Tên hiển thị cho người dùng. */
    String displayName();

    /** Các cột của mẫu, theo thứ tự. Tên cột chữ thường, số, gạch dưới; tên cột là tiêu đề của tệp. */
    List<ImportColumn> columns();

    /** Số dòng tối đa của một tệp khi loại này cần khác mức chung {@code mep.imports.max-rows}; trống là theo mức chung. */
    default OptionalInt maxRows() {
        return OptionalInt.empty();
    }

    /**
     * Cổng kiểm quyền tạo của loại danh mục, gọi **trước khi đọc thân tệp** (tải tệp lên tốn bộ nhớ nên người không có quyền không được
     * đi tới đó). Thân rỗng; chỉ cần có {@code @PreAuthorize} bằng quyền tạo của loại.
     */
    void authorize();

    /**
     * Kiểm các dòng: định dạng, trường bắt buộc, trùng trong chính tệp, trùng với dữ liệu đã có, tham chiếu thiếu. Trả mọi lỗi tìm
     * được (không dừng ở lỗi đầu); dòng không có lỗi thì không có phần tử nào mang số dòng của nó.
     */
    List<ImportIssue> validate(List<ImportRecord> rows);

    /** Ghi chính thức các dòng đã qua {@link #validate}; cả lô trong một transaction. */
    void commit(List<ImportRecord> rows);
}
