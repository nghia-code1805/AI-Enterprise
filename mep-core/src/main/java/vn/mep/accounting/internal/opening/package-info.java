/**
 * Số dư đầu kỳ (ADR 0045, mục 11.2): chứng từ {@code OPENING_BALANCE} nạp từ năm mẫu tệp (số dư tài khoản, công nợ theo hóa đơn, thẻ
 * TSCĐ, thẻ chi phí chờ phân bổ, chi phí dở dang theo lệnh), đối chiếu khi còn nháp, duyệt đủ cấp thì ghi bút toán {@code OPENING}, sinh công nợ mở và tạo thẻ.
 */
@NullMarked
package vn.mep.accounting.internal.opening;

import org.jspecify.annotations.NullMarked;
