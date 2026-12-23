/**
 * Hóa đơn bán (GĐ 2 lát 4, thiết kế GĐ 2 mục 6.5, ADR 0048 và 0049): lập từ dòng giao hàng chưa lập hóa đơn, duyệt đủ cấp thì gửi
 * phát hành hóa đơn điện tử, phát hành xong mới phát SAL-INV.
 */
@NullMarked
package vn.mep.sales.internal.invoice;

import org.jspecify.annotations.NullMarked;
