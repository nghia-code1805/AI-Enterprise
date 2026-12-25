-- Quyền của bảo trì thiết bị (ADR 0063, GĐ 5 lát 4a). Tenant đã có phải tạo vai trò và giao tay.
-- Module không đụng tới tiền nên không quyền nào nhạy cảm hay cần đăng nhập hai lớp.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'maintenance.equipment:read', 'maintenance', 'equipment', 'read', false, false, 'Xem thiết bị và chỉ số giờ máy'),
    (gen_random_uuid(), 'maintenance.equipment:create', 'maintenance', 'equipment', 'create', false, false, 'Khai thiết bị'),
    (gen_random_uuid(), 'maintenance.equipment:update', 'maintenance', 'equipment', 'update', false, false, 'Sửa, ngừng dùng thiết bị, ghi chỉ số giờ máy'),
    (gen_random_uuid(), 'maintenance.plan:read', 'maintenance', 'plan', 'read', false, false, 'Xem kế hoạch bảo trì'),
    (gen_random_uuid(), 'maintenance.plan:create', 'maintenance', 'plan', 'create', false, false, 'Lập kế hoạch bảo trì'),
    (gen_random_uuid(), 'maintenance.plan:update', 'maintenance', 'plan', 'update', false, false, 'Sửa, ngừng dùng kế hoạch bảo trì'),
    (gen_random_uuid(), 'maintenance.order:read', 'maintenance', 'order', 'read', false, false, 'Xem phiếu bảo trì'),
    (gen_random_uuid(), 'maintenance.order:create', 'maintenance', 'order', 'create', false, false, 'Lập phiếu bảo trì, phiếu sửa chữa'),
    (gen_random_uuid(), 'maintenance.order:update', 'maintenance', 'order', 'update', false, false, 'Sửa, hoàn thành phiếu bảo trì'),
    (gen_random_uuid(), 'maintenance.order:cancel', 'maintenance', 'order', 'cancel', false, false, 'Hủy phiếu bảo trì');
