/**
 * Khung chứng từ của module <b>Nền tảng</b> (mục 12.2, ADR 0017): cài đặt {@code DocumentLifecycle} (chuyển trạng thái, chặn
 * người lập tự duyệt, cấp số khi duyệt, hạn lưu trữ, mã băm lúc ghi sổ) và hai điểm mở rộng mà GĐ 0 thay bằng bản thật:
 * {@code DocumentNumberAllocator} (bộ cấp số, {@code plt.doc_sequence}) và {@code ApprovalFlowResolver} (luồng duyệt,
 * {@code plt.approval_flow}). Chỉ gói này được gọi {@code DocumentEntity.mark…} (quy tắc
 * {@code DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE}). Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.document;

import org.jspecify.annotations.NullMarked;
