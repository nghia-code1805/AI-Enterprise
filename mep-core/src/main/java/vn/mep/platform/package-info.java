/**
 * <b>Nền tảng</b> – schema PostgreSQL {@code plt}: cơ chế dùng chung đã làm ở nền tảng kỹ thuật (outbox, change feed, nhật ký thay đổi, khung job, khung chứng từ); phần nghiệp vụ làm ở GĐ 0.
 * <p>
 * Tenant và gói thuê bao; người dùng, vai trò, quyền theo đơn vị; luồng phê duyệt cấu hình được; đánh số chứng từ; nhật ký thay đổi; đính kèm; tham số pháp lý; hàng đợi sự kiện (outbox).
 * <p>
 * Chứng từ chính: —.<br>
 * Bảng đã có: {@code idempotency_record, shedlock, job_run, outbox_event, outbox_handled, change_feed, change_feed_horizon, audit_log, permission, app_user, role, role_permission, user_role, duty_exception, tenant, tenant_event, document_event, approval_flow, approval_flow_level, tenant_setting, separation_exception, doc_sequence}.<br>
 * Bảng làm ở GĐ 0: {@code legal_param, import_batch}.<br>
 * Gói con đã có (trong {@code internal}): audit (nhật ký thay đổi), changefeed, document (khung chứng từ, bộ cấp số), iam (người dùng, vai trò, quyền, tách nhiệm), job, json, outbox, persistence, security, tenant (sổ tenant, vận hành, khởi tạo), time, web (kèm idempotency). Gói con làm ở GĐ 0: legalparam.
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
