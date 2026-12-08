package vn.mep.platform.kernel;

import java.util.UUID;

/**
 * Đánh dấu một thực thể là <b>dòng con</b> của một chứng từ ({@link DocumentEntity}), để khung chứng từ ghi hành động
 * "sửa chứng từ" vào lịch sử ({@code plt.document_event}) mỗi khi dòng được thêm, sửa hoặc xóa (ADR 0022). Thực thể dòng
 * con của module nghiệp vụ cài interface này; thiếu thì người sửa dòng không bị tính là người đã sửa chứng từ, và
 * quy tắc kiến trúc {@code DOCUMENT_LINES_DECLARE_DOCUMENT_LINE} chặn trong build.
 * <p>
 * Hai hàm đọc thuộc tính đã nạp, không truy vấn database: được gọi trong lúc Hibernate flush.
 */
public interface DocumentLine {

    /** Mã loại của chứng từ cha, khớp {@link DocumentEntity#documentType()}. */
    String documentType();

    /** Id của chứng từ cha. */
    UUID documentId();
}
