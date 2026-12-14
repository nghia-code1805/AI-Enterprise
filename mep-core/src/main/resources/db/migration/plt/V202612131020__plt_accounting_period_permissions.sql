-- Quyền của kỳ kế toán (ADR 0032); không nhạy cảm, không cần MFA. Khóa kỳ (accounting.period:approve) và mở lại kỳ
-- (accounting.period:reopen, nhạy cảm) đã có từ V202612081000 và đã đặt requires_mfa ở V202612111700.
insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.period:read',   'accounting', 'period', 'read',   false, 'Xem kỳ kế toán'),
    (gen_random_uuid(), 'accounting.period:create', 'accounting', 'period', 'create', false, 'Mở năm tài chính (tạo 12 kỳ kế toán)');
