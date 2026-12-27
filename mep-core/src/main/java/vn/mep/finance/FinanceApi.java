package vn.mep.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * API công khai của module <b>Tài chính</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 */
public interface FinanceApi {

    /**
     * Thuế thu nhập doanh nghiệp đã nộp cho các kỳ của năm {@code year} bằng phiếu chi đã ghi sổ (ADR 0071), theo ngày nộp. Phiếu đảo là số âm ở ngày
     * phiếu đảo. Số nộp ghi bằng phiếu kế toán không có ở đây. Chạy trong transaction của người gọi, không kiểm quyền.
     */
    List<IncomeTaxPayment> corporateIncomeTaxPayments(int year);

    /**
     * @param quarter quý của kỳ thuế (kỳ tháng thì là quý chứa tháng đó); 0 là kỳ cả năm
     * @param paidOn  ngày của phiếu chi
     */
    record IncomeTaxPayment(int quarter, LocalDate paidOn, BigDecimal amount) {}
}
