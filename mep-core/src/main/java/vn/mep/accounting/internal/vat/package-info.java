/**
 * Khấu trừ thuế GTGT cuối tháng ACC-VAT (ADR 0040): chứng từ {@code VAT_DEDUCTION_RUN} do người dùng lập cho một tháng, hệ thống tính
 * số khấu trừ từ số dư sổ cái (thuế GTGT được khấu trừ 133 và thuế GTGT đầu ra 33311) và ghi Nợ 33311 / Có 133 khi duyệt đủ cấp.
 * Không có thẻ hay trạng thái riêng: số khấu trừ đọc lại từ sổ cái, nên chống tính hai lần bằng cách so với số dư lúc duyệt.
 */
@NullMarked
package vn.mep.accounting.internal.vat;

import org.jspecify.annotations.NullMarked;
