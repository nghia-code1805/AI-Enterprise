/**
 * Hóa đơn mua vào {@code SUPPLIER_INVOICE} (số {@code HDMV-<năm>-<6 chữ số>}, thiết kế GĐ 2 mục 5.3, ADR 0048): loại hàng hóa
 * đối chiếu 3 chiều với dòng nhận hàng theo đơn mua; lệch giá vượt dung sai thì thêm một cấp duyệt; duyệt đủ cấp thì điều chỉnh
 * giá trị tồn ({@code InventoryApi.adjustCost}) và phát PUR-INV; {@code POSTED} do bộ hạch toán qua
 * {@code SupplierInvoicePostingTarget}.
 */
@NullMarked
package vn.mep.purchasing.internal.supplierinvoice;

import org.jspecify.annotations.NullMarked;
