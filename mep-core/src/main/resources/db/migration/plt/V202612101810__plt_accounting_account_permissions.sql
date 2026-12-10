-- Quyền của hệ thống tài khoản kế toán (ADR 0029); không nhạy cảm.
insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.account:read',   'accounting', 'account', 'read',   false, 'Xem hệ thống tài khoản (danh mục TT99 và tài khoản chi tiết)'),
    (gen_random_uuid(), 'accounting.account:create', 'accounting', 'account', 'create', false, 'Mở tài khoản chi tiết'),
    (gen_random_uuid(), 'accounting.account:update', 'accounting', 'account', 'update', false, 'Sửa tên, ngừng dùng, bật lại tài khoản chi tiết');
