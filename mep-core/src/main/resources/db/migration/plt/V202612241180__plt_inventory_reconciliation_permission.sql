-- Quyền của lát 6 GĐ 2 (thiết kế GĐ 2 mục 8 và 11): đối chiếu tồn kho với sổ cái. Chỉ đọc số tổng theo tài khoản, không nhạy cảm.
-- Tenant đã có phải giao tay quyền mới cho vai trò.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'accounting.inventory-reconciliation:read', 'accounting', 'inventory-reconciliation', 'read', false, false, 'Xem đối chiếu giá trị tồn kho với số dư sổ cái');
