/**
 * <b>Tài chính</b> – schema PostgreSQL {@code fin}, làm ở GĐ 1.
 * <p>
 * Quỹ tiền mặt, tài khoản ngân hàng, thu chi, đối chiếu sao kê, kế hoạch dòng tiền, ngân sách, khoản vay.
 * <p>
 * Chứng từ chính: phiếu thu, phiếu chi, ủy nhiệm chi.<br>
 * Bảng dữ liệu cốt lõi: {@code cash_account, receipt, payment, bank_statement, budget, loan}.<br>
 * Đã có (ADR 0035): quỹ và tài khoản ngân hàng của doanh nghiệp {@code cash_account} (gói con {@code internal.cash}) và phiếu thu
 * {@code receipt}/{@code receipt_line} (FIN-RCV, gói con {@code internal.receipt}).<br>
 * Đã có (ADR 0036): phiếu chi {@code payment}/{@code payment_line} (FIN-PAY, gói con {@code internal.payment}).<br>
 * Đã có (ADR 0071): phiếu chi nộp thuế {@code payment_tax_line} (FIN-TAX), số còn phải nộp hỏi qua cổng {@code TaxBalances}.<br>
 * Đã có (ADR 0037): sao kê ngân hàng {@code bank_statement}/{@code bank_statement_line} và đối chiếu với phiếu thu, phiếu chi (gói con
 * {@code internal.bank}).<br>
 * Đã có (ADR 0061): lệnh chuyển tiền {@code transfer_order}, xuất tệp cho ngân hàng (gói con {@code internal.transfer}).<br>
 * Đã có (GĐ 5 lát 2c): yêu cầu lấy sao kê từ ngân hàng qua cổng tích hợp {@code bank_statement_request}.<br>
 * Gói con làm tiếp (trong {@code internal}): budget, loan.
 * <p>
 * Chỉ được phụ thuộc: {@code platform}, {@code platform :: kernel}, {@code masterdata}, và gói gốc {@code hr} để trả lương, nộp bảo hiểm và thuế
 * theo số {@code hr} giữ (ADR 0059).
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Tài chính",
        allowedDependencies = {"platform", "platform :: kernel", "masterdata", "hr"})
@NullMarked
package vn.mep.finance;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
