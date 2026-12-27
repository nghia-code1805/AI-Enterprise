/**
 * Chuyển lợi nhuận đầu năm 4212 sang 4211 (ADR 0071): chứng từ {@code PROFIT_TRANSFER} ngày 01/01, hệ thống tính dòng từ sổ cái, duyệt đủ cấp thì ghi sổ.
 * Còn số phải chuyển thì không khóa được tháng 1.
 */
@NullMarked
package vn.mep.accounting.internal.profit;

import org.jspecify.annotations.NullMarked;
