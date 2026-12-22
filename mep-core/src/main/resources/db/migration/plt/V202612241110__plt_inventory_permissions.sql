-- Quyền của kho lõi (GĐ 2 lát 1, ADR 0046, thiết kế GĐ 2 mục 11). Xem giá vốn dùng quyền nhạy cảm inventory.cost:read đã có
-- từ GĐ 0. Đổi phương pháp giá xuất kho cần đăng nhập hai lớp (ADR 0023). Tenant đã có phải giao tay quyền mới cho vai trò.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'inventory.stock-move:read',      'inventory', 'stock-move',      'read',    false, false, 'Xem phiếu nhập, xuất, chuyển kho và lô hàng'),
    (gen_random_uuid(), 'inventory.stock-move:create',    'inventory', 'stock-move',      'create',  false, false, 'Lập, sửa, trình phiếu kho ở kho được giao; lập phiếu đảo'),
    (gen_random_uuid(), 'inventory.stock-move:update',    'inventory', 'stock-move',      'update',  false, false, 'Sửa số lượng, vị trí, lô trên phiếu kho nháp ở kho được giao'),
    (gen_random_uuid(), 'inventory.stock-move:approve',   'inventory', 'stock-move',      'approve', false, false, 'Xác nhận (duyệt) phiếu kho ở kho được giao: tồn và giá trị đổi khi duyệt đủ cấp'),
    (gen_random_uuid(), 'inventory.stock-balance:read',   'inventory', 'stock-balance',   'read',    false, false, 'Xem tồn kho, số đang giữ và số có thể bán'),
    (gen_random_uuid(), 'inventory.costing-policy:read',  'inventory', 'costing-policy',  'read',    false, false, 'Xem phương pháp giá xuất kho'),
    (gen_random_uuid(), 'inventory.costing-policy:update','inventory', 'costing-policy',  'update',  false, true,  'Đổi phương pháp giá xuất kho (chỉ khi năm hiện tại chưa có phiếu kho ghi sổ)');
