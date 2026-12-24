package vn.mep.manufacturing;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Hoạt động của một lệnh sản xuất tới cuối một tháng, cho giá thành (thiết kế GĐ 3 mục 6 và 9.3). Số của phiếu đảo tính vào tháng của ngày
 * đảo. Giờ và tiền khoán là số trong tháng; số lượng lũy kế tính tới hết ngày cuối tháng.
 *
 * @param closed            lệnh đã đóng ở ngày cuối tháng trở về trước
 * @param machineHours      giờ máy đã báo trong tháng
 * @param laborHours        giờ công đã báo trong tháng
 * @param pieceworkAmount   tiền khoán trong tháng (VND), tổng các dòng phiếu báo đã làm tròn từng dòng
 * @param operations        công đoạn theo thứ tự làm; trống khi lệnh không có quy trình
 * @param receivedInMonth   số nhập kho trong tháng (đạt)
 * @param receivedToDate    số nhập kho lũy kế (đạt)
 * @param rejectedToDate    số không đạt lúc nhập kho, lũy kế
 * @param receivedAmountInMonth giá tạm (VND) của hàng nhập kho trong tháng
 * @param scrapAmountInMonth    giá trị (VND) phế liệu thu hồi trong tháng
 */
public record ProductionActivity(
        ProductionOrderInfo order,
        boolean closed,
        BigDecimal machineHours,
        BigDecimal laborHours,
        BigDecimal pieceworkAmount,
        List<Operation> operations,
        BigDecimal receivedInMonth,
        BigDecimal receivedToDate,
        BigDecimal rejectedToDate,
        BigDecimal receivedAmountInMonth,
        BigDecimal scrapAmountInMonth) {

    /**
     * Một công đoạn: giờ công chuẩn cho một sản phẩm và số đạt, số hỏng lũy kế.
     *
     * @param standardLaborHours giờ công chuẩn cho một sản phẩm
     */
    public record Operation(
            UUID id, int opNo, BigDecimal standardLaborHours, BigDecimal goodToDate, BigDecimal rejectedToDate) {}
}
