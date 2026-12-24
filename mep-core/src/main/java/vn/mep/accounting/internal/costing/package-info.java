/**
 * Giá thành theo lệnh sản xuất (mục 7, ADR 0052, thiết kế GĐ 3 mục 9): chứng từ {@code COSTING_RUN} do người dùng lập cho một tháng, hệ
 * thống đọc chi phí từ sổ cái, sản lượng và giờ công từ {@code manufacturing}, dòng chảy hàng từ {@code inventory} rồi tính giá thành từng
 * lệnh. {@link vn.mep.accounting.internal.costing.Costing} là bộ tính thuần Java, không đọc database. Tiêu thức chia 622, 627 của từng đơn
 * vị ở {@code acc.cost_allocation_basis}.
 */
@NullMarked
package vn.mep.accounting.internal.costing;

import org.jspecify.annotations.NullMarked;
