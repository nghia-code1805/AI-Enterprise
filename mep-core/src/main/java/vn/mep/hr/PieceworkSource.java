package vn.mep.hr;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Cổng lấy tiền khoán từ xưởng cho bảng lương (ADR 0058): {@code hr} khai, {@code manufacturing} cài, vì {@code hr} không được phụ thuộc
 * {@code manufacturing}. Gọi trong transaction, không kiểm quyền.
 */
public interface PieceworkSource {

    /**
     * Tiền khoán của các phiếu báo công đoạn đã ghi sổ có ngày trong {@code month}, gộp theo (nhân viên, phân xưởng, lệnh) và xếp theo ba id đó.
     * Phiếu đảo tính vào tháng của ngày đảo nên số có thể âm.
     */
    List<PieceworkTotal> piecework(YearMonth month);

    /** @param laborHours giờ công báo ở xưởng, để so với bảng công */
    record PieceworkTotal(
            UUID employeeId, UUID orgUnitId, UUID productionOrderId, BigDecimal amount, BigDecimal laborHours) {}
}
