/**
 * <b>Bán hàng</b> – schema PostgreSQL {@code sal}, làm ở GĐ 2.
 * <p>
 * Bảng giá, chiết khấu, báo giá, đơn hàng, hạn mức công nợ, giao hàng, hóa đơn điện tử, hàng trả lại; CRM cơ bản (cơ hội, lịch chăm sóc).
 * <p>
 * Chứng từ chính: báo giá, đơn bán, hóa đơn.<br>
 * Bảng dữ liệu cốt lõi: {@code price_list, quotation, sales_order, sales_order_line, invoice, invoice_line, sales_return}.<br>
 * Gói con (trong {@code internal}): pricing, quotation, order, delivery, invoice, returns.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(displayName = "Bán hàng")
@NullMarked
package vn.mep.sales;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
