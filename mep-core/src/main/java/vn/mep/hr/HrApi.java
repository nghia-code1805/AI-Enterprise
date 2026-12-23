package vn.mep.hr;

import java.util.Optional;
import java.util.UUID;

/**
 * API công khai của module <b>Nhân sự – Tiền lương</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Dự kiến thêm ở GĐ 4: chi phí lương đã duyệt theo kỳ (622, cho giá thành) và cổng lấy sản lượng khoán do {@code manufacturing} cài (ADR
 * 0054). {@code hr} không bao giờ phụ thuộc {@code manufacturing}.
 */
public interface HrApi {

    /**
     * Nhân viên của tenant hiện tại ở mọi trạng thái, đọc kèm khóa chia sẻ ({@code FOR SHARE}) tới hết transaction của người gọi. Gọi
     * trong transaction không chỉ đọc.
     */
    Optional<EmployeeInfo> employee(UUID employeeId);

    /** Id của nhân viên có mã {@code code} (không phân biệt hoa thường) ở mọi trạng thái, không khóa dòng: cho tệp nhập. */
    Optional<UUID> employeeIdByCode(String code);
}
