-- Quyền của lát 2 GĐ 3 (thiết kế GĐ 3 mục 11): phiếu báo công đoạn. Tenant đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'manufacturing.operation-report:read', 'manufacturing', 'operation-report', 'read', false, false, 'Xem phiếu báo công đoạn'),
    (gen_random_uuid(), 'manufacturing.operation-report:create', 'manufacturing', 'operation-report', 'create', false, false, 'Lập, sửa, trình, đảo phiếu báo công đoạn'),
    (gen_random_uuid(), 'manufacturing.operation-report:approve', 'manufacturing', 'operation-report', 'approve', false, false, 'Duyệt, trả về phiếu báo công đoạn');
