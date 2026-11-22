/**
 * <b>Tài chính</b> – schema PostgreSQL {@code fin}, làm ở GĐ 1.
 * <p>
 * Quỹ tiền mặt, tài khoản ngân hàng, thu chi, đối chiếu sao kê, kế hoạch dòng tiền, ngân sách, khoản vay.
 * <p>
 * Chứng từ chính: phiếu thu, phiếu chi, ủy nhiệm chi.<br>
 * Bảng dữ liệu cốt lõi: {@code cash_account, receipt, payment, bank_statement, budget, loan}.<br>
 * Gói con (trong {@code internal}): cash, bank, budget, loan.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(displayName = "Tài chính")
@NullMarked
package vn.mep.finance;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
