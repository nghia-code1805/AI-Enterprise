/**
 * Đơn mua {@code PURCHASE_ORDER} (số {@code DMH-<năm>-<6 chữ số>}, thiết kế GĐ 2 mục 5.1 và 5.2): duyệt theo tổng sau thuế
 * (M-3), dừng ở {@code APPROVED}, đóng phần còn lại bằng {@code close}; {@code PurchaseOrderStockSource} là nguồn của phiếu nhập
 * kho (PUR-GR, PUR-GR-REV).
 */
@NullMarked
package vn.mep.purchasing.internal.order;

import org.jspecify.annotations.NullMarked;
