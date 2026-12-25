-- Quyền của lát 3 GĐ 4 (thiết kế GĐ 4 mục 9): bảng lương. Tenant đã có phải giao tay quyền và tạo luồng PAYROLL.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'hr.payroll:read', 'hr', 'payroll', 'read', false, false, 'Xem bảng lương và số tổng, không gồm lương từng người'),
    (gen_random_uuid(), 'hr.payroll:create', 'hr', 'payroll', 'create', false, false, 'Lập, trình bảng lương'),
    (gen_random_uuid(), 'hr.payroll:update', 'hr', 'payroll', 'update', false, false, 'Nhập số của tháng, tính bảng lương'),
    (gen_random_uuid(), 'hr.payroll:approve', 'hr', 'payroll', 'approve', true, true, 'Duyệt, trả về bảng lương'),
    (gen_random_uuid(), 'hr.payroll:export', 'hr', 'payroll', 'export', true, false, 'Xuất phiếu lương và bảng lương ra tệp');
