/**
 * <b>Kho</b> – schema PostgreSQL {@code inv}, làm ở GĐ 2.
 * <p>
 * Nhập, xuất, chuyển kho, kiểm kê; tồn theo lô, serial, vị trí; giữ hàng; tính giá xuất kho. Tồn kho chỉ thay đổi qua phiếu kho (một bảng stock_move cho mọi biến động).
 * <p>
 * Chứng từ chính: phiếu nhập, xuất, chuyển kho, kiểm kê.<br>
 * Bảng dữ liệu cốt lõi: {@code stock_move, stock_balance, lot, reservation, cost_layer}.<br>
 * Gói con (trong {@code internal}): movement, balance, lot, reservation, valuation.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(displayName = "Kho")
@NullMarked
package vn.mep.inventory;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
