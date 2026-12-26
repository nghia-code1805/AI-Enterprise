package vn.mep.contracts.integration;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Nội dung việc {@link IntegrationJobTypes#EINVOICE_ISSUE}: tự đủ để phát hành, thuế đã tính ở lõi, gateway không tính lại. Địa chỉ
 * người bán và tài khoản dịch vụ hóa đơn của từng doanh nghiệp là cấu hình của gateway (ADR 0049).
 *
 * @param invoiceId   id hóa đơn bán ở lõi
 * @param docNo       số chứng từ nội bộ {@code HDB-…}
 * @param docDate     ngày chứng từ nội bộ (ngày hóa đơn điện tử do nhà cung cấp trả)
 * @param seller      người bán (pháp nhân của đơn vị bán hàng)
 * @param buyer       người mua
 * @param lines       các dòng hàng
 * @param amount      tổng trước thuế (VND)
 * @param vatAmount   tổng thuế GTGT (VND)
 * @param totalAmount tổng thanh toán (VND)
 */
public record EInvoiceIssueRequest(
        UUID invoiceId,
        String docNo,
        LocalDate docDate,
        Party seller,
        Party buyer,
        List<Line> lines,
        BigDecimal amount,
        BigDecimal vatAmount,
        BigDecimal totalAmount) {

    /** Người bán hoặc người mua. Người mua không có mã số thuế là cá nhân. */
    public record Party(
            String name, @Nullable String taxCode, @Nullable String address) {}

    /**
     * Một dòng hàng.
     *
     * @param unit        tên đơn vị tính cơ sở
     * @param unitPrice   đơn giá trước thuế, sau chiết khấu
     * @param vatCategory loại thuế: {@code STANDARD}, {@code REDUCED}, {@code ZERO}, {@code EXEMPT}, {@code NOT_DECLARED}
     * @param vatRate     thuế suất, phần trăm
     */
    public record Line(
            int lineNo,
            @Nullable String itemCode,
            String itemName,
            String unit,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal amount,
            String vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount) {}
}
