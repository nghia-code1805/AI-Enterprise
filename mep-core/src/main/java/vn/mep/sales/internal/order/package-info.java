/**
 * Đơn bán {@code SALES_ORDER} (số {@code DBH-<năm>-<6 chữ số>}, thiết kế GĐ 2 mục 6.2–6.4): trình kiểm hạn mức công nợ
 * (ADR 0047) và mức chiết khấu, vượt thì đi luồng {@code SALES_ORDER_EXCEPTION}; duyệt cấp cuối kiểm lại hạn mức và giữ hàng;
 * dừng ở {@code APPROVED}, đóng phần còn lại bằng {@code close}. {@code SalesOrderStockSource} là nguồn của phiếu xuất kho
 * (SAL-DLV, SAL-DLV-REV).
 */
@NullMarked
package vn.mep.sales.internal.order;

import org.jspecify.annotations.NullMarked;
