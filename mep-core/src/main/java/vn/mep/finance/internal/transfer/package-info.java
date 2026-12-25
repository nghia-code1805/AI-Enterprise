/**
 * Lệnh chuyển tiền (ADR 0061): gom phiếu chi đã duyệt của một quỹ ngân hàng thành một danh sách, xuất ra tệp để nạp lên trang của ngân hàng. Không
 * phải chứng từ và không tạo bút toán; rủi ro phải chặn ở đây là trả một phiếu hai lần và để lộ số tài khoản, tiền lương.
 */
@NullMarked
package vn.mep.finance.internal.transfer;

import org.jspecify.annotations.NullMarked;
