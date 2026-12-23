-- Quyền kiểm kê kho (GĐ 2 lát 5b, thiết kế GĐ 2 mục 4.6 và 11). Không nhạy cảm, không cần đăng nhập hai lớp. Tenant đã có phải giao tay
-- quyền cho vai trò và tạo tay luồng duyệt STOCK_COUNT (thiếu luồng thì không trình được biên bản kiểm kê).

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'inventory.stock-count:read',    'inventory', 'stock-count', 'read',    false, false, 'Xem biên bản kiểm kê kho'),
    (gen_random_uuid(), 'inventory.stock-count:create',  'inventory', 'stock-count', 'create',  false, false, 'Lập, nhập số đếm, trình biên bản kiểm kê ở kho được giao'),
    (gen_random_uuid(), 'inventory.stock-count:approve', 'inventory', 'stock-count', 'approve', false, false, 'Duyệt biên bản kiểm kê (điều chỉnh tồn và hạch toán chênh lệch)');
