-- Quyền của lát 5 GĐ 2, phần bán (thiết kế GĐ 2 mục 6.6 và 11): hàng bán bị trả lại và giảm giá. Không nhạy cảm, không cần đăng nhập hai
-- lớp. Tenant đã có phải giao tay quyền mới cho vai trò.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'sales.return:read',    'sales', 'return', 'read',    false, false, 'Xem chứng từ hàng bán bị trả lại, giảm giá và tải XML hóa đơn điều chỉnh'),
    (gen_random_uuid(), 'sales.return:create',  'sales', 'return', 'create',  false, false, 'Lập, sửa, trình chứng từ hàng bán bị trả lại, giảm giá'),
    (gen_random_uuid(), 'sales.return:approve', 'sales', 'return', 'approve', false, false, 'Duyệt chứng từ hàng bán bị trả lại, giảm giá (gửi phát hành hóa đơn điều chỉnh) và gửi lại khi phát hành lỗi');
