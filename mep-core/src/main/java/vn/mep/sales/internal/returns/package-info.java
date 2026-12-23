/**
 * Hàng bán bị trả lại và giảm giá sau bán (GĐ 2 lát 5, thiết kế GĐ 2 mục 6.6, ADR 0048 và 0049): hóa đơn điều chỉnh giảm rồi SAL-RET, và
 * phiếu nhập kho hàng trả lại (SAL-RET-GR) độc lập về thời điểm.
 */
@NullMarked
package vn.mep.sales.internal.returns;

import org.jspecify.annotations.NullMarked;
