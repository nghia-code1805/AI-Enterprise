-- Quyền của lát 2 GĐ 4 (thiết kế GĐ 4 mục 9): khoản lương. Tenant đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'hr.pay-component:read', 'hr', 'pay-component', 'read', false, false, 'Xem khoản lương và công thức'),
    (gen_random_uuid(), 'hr.pay-component:create', 'hr', 'pay-component', 'create', false, false, 'Khai khoản lương, lập phiên bản công thức'),
    (gen_random_uuid(), 'hr.pay-component:update', 'hr', 'pay-component', 'update', false, false, 'Sửa, đưa vào dùng, ngừng dùng khoản lương');
