-- Quyền của quỹ và phiếu thu (ADR 0035). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt
-- (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'finance.cash-account:read',   'finance', 'cash-account', 'read',    false, 'Xem quỹ tiền mặt và tài khoản ngân hàng của doanh nghiệp'),
    (gen_random_uuid(), 'finance.cash-account:create', 'finance', 'cash-account', 'create',  false, 'Mở quỹ tiền mặt hoặc tài khoản ngân hàng của doanh nghiệp'),
    (gen_random_uuid(), 'finance.cash-account:update', 'finance', 'cash-account', 'update',  false, 'Sửa, ngừng dùng, dùng lại quỹ hoặc tài khoản ngân hàng'),
    (gen_random_uuid(), 'finance.receipt:read',        'finance', 'receipt',      'read',    false, 'Xem phiếu thu'),
    (gen_random_uuid(), 'finance.receipt:create',      'finance', 'receipt',      'create',  false, 'Lập, sửa, trình, xóa nháp phiếu thu'),
    (gen_random_uuid(), 'finance.receipt:approve',     'finance', 'receipt',      'approve', false, 'Duyệt hoặc trả về phiếu thu (duyệt đủ cấp thì phát sự kiện FIN-RCV để hạch toán)');
