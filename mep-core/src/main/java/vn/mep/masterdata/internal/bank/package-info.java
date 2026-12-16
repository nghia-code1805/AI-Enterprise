/**
 * Tài khoản ngân hàng của khách hàng và nhà cung cấp (ADR 0036). Tài khoản nhà cung cấp là dữ liệu nhạy cảm: đọc và sửa đều có
 * quyền riêng, và thời điểm đổi tài khoản ({@code details_changed_at}) là căn cứ của quy tắc "thanh toán trong 7 ngày sau khi đổi
 * cần thêm một cấp duyệt" (mục 10.3).
 */
@NullMarked
package vn.mep.masterdata.internal.bank;

import org.jspecify.annotations.NullMarked;
