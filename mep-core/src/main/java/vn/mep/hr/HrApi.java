package vn.mep.hr;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * API công khai của module <b>Nhân sự – Tiền lương</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Tiền khoán đi theo chiều ngược lại qua {@link PieceworkSource}: {@code hr} không bao giờ phụ thuộc {@code manufacturing}.
 */
public interface HrApi {

    /**
     * Nhân viên của tenant hiện tại ở mọi trạng thái, đọc kèm khóa chia sẻ ({@code FOR SHARE}) tới hết transaction của người gọi. Gọi
     * trong transaction không chỉ đọc.
     */
    Optional<EmployeeInfo> employee(UUID employeeId);

    /** Id của nhân viên có mã {@code code} (không phân biệt hoa thường) ở mọi trạng thái, không khóa dòng: cho tệp nhập. */
    Optional<UUID> employeeIdByCode(String code);

    /**
     * Gọi trong transaction ghi sổ hoặc đảo phiếu báo công đoạn, sau {@code StockDateGuard.requireOpen}: giữ khóa chia sẻ tháng của {@code date}
     * tới hết transaction để việc duyệt bảng lương không chen giữa.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-HR-PAYROLL-CLOSED} khi một trong {@code employeeIds} có bảng lương đã duyệt của tháng
     */
    void requirePieceworkOpen(LocalDate date, Collection<UUID> employeeIds);

    /** Số bảng lương và phiếu đảo bảng lương có ngày trong khoảng mà chưa duyệt đủ cấp, nên chưa có sự kiện hạch toán. */
    long unapprovedPayrolls(LocalDate from, LocalDate to);

    /** Pháp nhân có người có hợp đồng hiệu lực trong tháng mà chưa lập bảng lương. */
    List<UUID> unitsWithoutPayroll(YearMonth month);
}
