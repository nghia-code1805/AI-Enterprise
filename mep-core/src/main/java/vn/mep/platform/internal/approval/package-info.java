/**
 * Luồng duyệt cấu hình được (mục 10.4, ADR 0022): thực thể {@code plt.approval_flow} và {@code approval_flow_level} (gắn
 * {@code @AuditTrail}), bộ chọn luồng theo loại và giá trị chứng từ ({@code ConfiguredApprovalFlowResolver}, thay luồng một
 * cấp mặc định của khung chứng từ), dịch vụ và endpoint {@code /api/approval-flows}.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.approval;

import org.jspecify.annotations.NullMarked;
