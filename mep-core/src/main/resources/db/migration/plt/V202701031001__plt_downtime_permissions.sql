-- Quyền ghi giờ dừng máy (GĐ 5 lát 4c). Tenant đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'maintenance.downtime:read', 'maintenance', 'downtime', 'read', false, false, 'Xem giờ dừng máy'),
    (gen_random_uuid(), 'maintenance.downtime:create', 'maintenance', 'downtime', 'create', false, false, 'Ghi lần dừng máy'),
    (gen_random_uuid(), 'maintenance.downtime:update', 'maintenance', 'downtime', 'update', false, false, 'Sửa, kết thúc, hủy lần dừng máy');
