/**
 * Đánh giá lại số dư ngoại tệ cuối tháng ACC-FX (ADR 0041, bước 4c): chứng từ {@code FX_REVALUATION_RUN} do người dùng lập cho một
 * tháng, hệ thống tính dòng từ số dư ngoại tệ của sổ cái và tỷ giá cuối tháng, duyệt đủ cấp thì ghi chênh lệch qua 413 và kết chuyển số
 * ròng sang 515/635. Không có thẻ hay trạng thái riêng: số dư đọc lại từ sổ cái, nên chống tính hai lần bằng cách so lại lúc trình và
 * duyệt (như khấu trừ thuế GTGT, ADR 0040).
 */
@NullMarked
package vn.mep.accounting.internal.fx;

import org.jspecify.annotations.NullMarked;
