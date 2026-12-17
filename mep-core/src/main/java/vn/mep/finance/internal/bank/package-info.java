/**
 * Sao kê ngân hàng và đối chiếu với phiếu thu, phiếu chi (ADR 0037): {@code fin.bank_statement} và
 * {@code fin.bank_statement_line}. Sao kê là dữ liệu ngân hàng giao sang (không phải chứng từ), khớp một–một với chứng từ đã duyệt
 * của cùng tài khoản ngân hàng; không tạo bút toán.
 */
@NullMarked
package vn.mep.finance.internal.bank;

import org.jspecify.annotations.NullMarked;
