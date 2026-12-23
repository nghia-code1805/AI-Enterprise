-- Quyền của lát 1 GĐ 3 (thiết kế GĐ 3 mục 11): lệnh sản xuất. Cài đặt sản xuất dùng manufacturing.plan. Tenant đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'manufacturing.order:read', 'manufacturing', 'order', 'read', false, false, 'Xem lệnh sản xuất'),
    (gen_random_uuid(), 'manufacturing.order:create', 'manufacturing', 'order', 'create', false, false, 'Lập, sửa, trình lệnh sản xuất'),
    (gen_random_uuid(), 'manufacturing.order:approve', 'manufacturing', 'order', 'approve', false, false, 'Duyệt, trả về lệnh sản xuất'),
    (gen_random_uuid(), 'manufacturing.order:cancel', 'manufacturing', 'order', 'cancel', false, false, 'Đóng lệnh sản xuất');
