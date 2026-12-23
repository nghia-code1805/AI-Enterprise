package vn.mep.contracts.integration;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Nội dung việc {@link IntegrationJobTypes#EINVOICE_ADJUST}: hóa đơn điều chỉnh <b>giảm</b> cho hàng bán bị trả lại hoặc giảm giá. Mọi số
 * tiền và số lượng là phần giảm, viết số dương.
 *
 * @param returnId    id chứng từ hàng trả lại ở lõi
 * @param docNo       số chứng từ nội bộ {@code TL-…}
 * @param docDate     ngày chứng từ nội bộ
 * @param reason      lý do điều chỉnh
 * @param original    hóa đơn bị điều chỉnh
 * @param seller      người bán
 * @param buyer       người mua
 * @param lines       các dòng điều chỉnh
 * @param amount      tổng giảm trước thuế (VND)
 * @param vatAmount   tổng thuế giảm (VND)
 * @param totalAmount tổng thanh toán giảm (VND)
 */
public record EInvoiceAdjustRequest(
        UUID returnId,
        String docNo,
        LocalDate docDate,
        String reason,
        EInvoiceIssued original,
        EInvoiceIssueRequest.Party seller,
        EInvoiceIssueRequest.Party buyer,
        List<Line> lines,
        BigDecimal amount,
        BigDecimal vatAmount,
        BigDecimal totalAmount) {

    /**
     * Một dòng điều chỉnh.
     *
     * @param quantity số lượng trả lại; trống khi chỉ giảm giá
     */
    public record Line(
            int lineNo,
            String itemCode,
            String itemName,
            String unit,
            @Nullable BigDecimal quantity,
            BigDecimal amount,
            String vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount) {}
}
