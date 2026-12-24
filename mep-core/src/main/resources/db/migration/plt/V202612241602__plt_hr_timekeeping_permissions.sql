-- Quyền của lát 1 GĐ 4 (thiết kế GĐ 4 mục 9): thiết lập, bảng công, nghỉ phép. Tenant đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'hr.setting:read', 'hr', 'setting', 'read', false, false, 'Xem thiết lập lương, ngày lễ, vùng lương, ca'),
    (gen_random_uuid(), 'hr.setting:update', 'hr', 'setting', 'update', false, false, 'Sửa thiết lập lương, ngày lễ, vùng lương, ca'),
    (gen_random_uuid(), 'hr.timesheet:read', 'hr', 'timesheet', 'read', false, false, 'Xem bảng công'),
    (gen_random_uuid(), 'hr.timesheet:create', 'hr', 'timesheet', 'create', false, false, 'Lập, sửa, trình, đảo bảng công'),
    (gen_random_uuid(), 'hr.timesheet:approve', 'hr', 'timesheet', 'approve', false, false, 'Duyệt, trả về bảng công'),
    (gen_random_uuid(), 'hr.leave:read', 'hr', 'leave', 'read', false, false, 'Xem đơn nghỉ và số dư phép'),
    (gen_random_uuid(), 'hr.leave:create', 'hr', 'leave', 'create', false, false, 'Lập, sửa, trình, hủy đơn nghỉ; khai phép năm'),
    (gen_random_uuid(), 'hr.leave:approve', 'hr', 'leave', 'approve', false, false, 'Duyệt, trả về đơn nghỉ');
