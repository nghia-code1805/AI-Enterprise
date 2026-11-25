/**
 * <b>Nền tảng</b> – schema PostgreSQL {@code plt}, làm ở GĐ 0.
 * <p>
 * Tenant và gói thuê bao; người dùng, vai trò, quyền theo đơn vị; luồng phê duyệt cấu hình được; đánh số chứng từ; nhật ký thay đổi; đính kèm; tham số pháp lý; hàng đợi sự kiện (outbox).
 * <p>
 * Chứng từ chính: —.<br>
 * Bảng dữ liệu cốt lõi: {@code tenant, app_user, role, permission, role_permission, user_role, approval_flow, approval_step, doc_sequence, audit_log, legal_param, outbox_event, import_batch}.<br>
 * Gói con đã có (trong {@code internal}): audit (nhật ký thay đổi), changefeed, document (khung chứng từ), job, outbox, persistence, security, web (kèm idempotency). Gói con làm ở GĐ 0: tenant, iam, approval, numbering, legalparam.
 * <p>
 * Giao diện công khai: {@code PlatformApi} (phát sự kiện outbox, báo thay đổi cho giao diện), {@code OutboxHandler}, {@code DocumentLifecycle}; gói {@code kernel} (nhân dùng chung: thực thể nền, {@code TenantContext}, {@code Amounts}, mã lỗi) mở cho mọi module (ADR 0012, ADR 0017).
 * <p>
 * Không phụ thuộc module nào (tầng dưới cùng).
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Nền tảng",
        allowedDependencies = {})
@NullMarked
package vn.mep.platform;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
