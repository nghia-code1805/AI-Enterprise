-- Quyền của lát 4 GĐ 2 (thiết kế GĐ 2 mục 6.5, 7 và 11): hóa đơn bán và theo dõi việc tích hợp. Không quyền nào nhạy cảm hay cần đăng
-- nhập hai lớp. Tenant đã có phải giao tay quyền mới cho vai trò.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'sales.invoice:read',            'sales',    'invoice',         'read',    false, false, 'Xem hóa đơn bán, tải XML hóa đơn điện tử, xem dòng giao hàng chưa lập hóa đơn'),
    (gen_random_uuid(), 'sales.invoice:create',          'sales',    'invoice',         'create',  false, false, 'Lập, sửa, trình hóa đơn bán'),
    (gen_random_uuid(), 'sales.invoice:approve',         'sales',    'invoice',         'approve', false, false, 'Duyệt hóa đơn bán (gửi phát hành hóa đơn điện tử) và gửi lại khi phát hành lỗi'),
    (gen_random_uuid(), 'platform.integration-job:read', 'platform', 'integration-job', 'read',    false, false, 'Xem việc gửi sang hệ thống ngoài (hóa đơn điện tử) và lỗi của nó');
