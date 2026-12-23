/**
 * Phần nội bộ của module <b>Bán hàng</b>: mã lỗi ({@code SalesErrorCode}), khóa advisory ({@code SalesLocks}), cổng chặn ngừng
 * dùng dữ liệu chủ ({@code SalesMasterDataUsage}) và các gói con setting, pricelist, quotation, order, delivery (lát 3 của
 * GĐ 2); invoice, returns làm ở lát sau.
 * <p>
 * Module khác không được truy cập gói này; Spring Modulith chặn trong ModularityTests.
 */
@NullMarked
package vn.mep.sales.internal;

import org.jspecify.annotations.NullMarked;
