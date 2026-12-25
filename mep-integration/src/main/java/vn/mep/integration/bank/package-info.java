/**
 * Ngân hàng: lấy sao kê của một tài khoản về lõi ({@code BANK_STATEMENT_FETCH}, thiết kế GĐ 5 lát 2 mục 6). Chỉ đọc: gateway không gửi lệnh
 * chuyển tiền. Chưa nối ngân hàng nào thì gateway vẫn chạy và trả lời đúng như vậy, vì doanh nghiệp còn đường nạp sao kê từ tệp.
 */
@NullMarked
package vn.mep.integration.bank;

import org.jspecify.annotations.NullMarked;
