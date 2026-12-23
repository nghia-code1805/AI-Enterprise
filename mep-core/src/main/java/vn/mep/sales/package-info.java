/**
 * <b>Bán hàng</b> – schema PostgreSQL {@code sal}, làm ở GĐ 2.
 * <p>
 * Bảng giá, chiết khấu, báo giá, đơn hàng, hạn mức công nợ, giao hàng, hóa đơn điện tử, hàng trả lại; CRM cơ bản (cơ hội, lịch chăm sóc).
 * <p>
 * Chứng từ chính: báo giá, đơn bán, hóa đơn.<br>
 * Bảng dữ liệu cốt lõi: {@code sales_setting, price_list, quotation, sales_order, sales_order_line, delivery_line}; hóa đơn
 * bán và hàng trả lại làm ở lát sau của GĐ 2.<br>
 * Gói con (trong {@code internal}): setting (cài đặt bán hàng), pricelist (bảng giá), quotation (báo giá), order (đơn bán và
 * nguồn phiếu xuất kho), delivery (dòng giao hàng).
 * <p>
 * Phụ thuộc {@code inventory} (cổng {@code StockMoveSource}, ATP và giữ hàng của {@code InventoryApi}) và
 * {@code inventory :: events} ({@code GroupAmounts}): thiết kế GĐ 2 mục 1. Công nợ để kiểm hạn mức đọc qua cổng
 * {@link vn.mep.sales.ReceivableExposure} do {@code accounting} cài (đảo phụ thuộc, ADR 0047).
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Bán hàng",
        allowedDependencies = {"platform", "platform :: kernel", "masterdata", "inventory", "inventory :: events"})
@NullMarked
package vn.mep.sales;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
