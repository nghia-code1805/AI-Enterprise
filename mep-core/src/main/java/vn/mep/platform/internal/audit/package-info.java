/**
 * Nhật ký thay đổi (mục 9, ADR 0017): {@code AuditEventListener} nghe sự kiện thêm/sửa/xóa của Hibernate cho thực thể
 * {@code @AuditTrail}, {@code AuditWriter} ghi {@code plt.audit_log} trong cùng transaction trước khi commit,
 * {@code AuditOrigin} là "từ đâu" của thay đổi (request hay job), và {@code TenantConsistencyListener} chặn đổi
 * {@code TenantContext} giữa transaction. Nội bộ module <b>Nền tảng</b>; module khác chỉ dùng {@code @AuditTrail} ở
 * {@code kernel}.
 */
@NullMarked
package vn.mep.platform.internal.audit;

import org.jspecify.annotations.NullMarked;
