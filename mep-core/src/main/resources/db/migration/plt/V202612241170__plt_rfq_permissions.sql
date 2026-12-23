-- Quyền của lát 5 GĐ 2, phần mua (thiết kế GĐ 2 mục 5 và 11): yêu cầu báo giá. Không nhạy cảm, không cần đăng nhập hai lớp; giá nhà
-- cung cấp báo ẩn theo purchasing.price:read. Tenant đã có phải giao tay quyền mới cho vai trò.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'purchasing.rfq:read',   'purchasing', 'rfq', 'read',   false, false, 'Xem yêu cầu báo giá và so sánh giá các nhà cung cấp'),
    (gen_random_uuid(), 'purchasing.rfq:create', 'purchasing', 'rfq', 'create', false, false, 'Lập yêu cầu báo giá'),
    (gen_random_uuid(), 'purchasing.rfq:update', 'purchasing', 'rfq', 'update', false, false, 'Sửa, ghi giá nhà cung cấp báo, hủy yêu cầu báo giá và chọn nhà cung cấp (sinh đơn mua nháp, cần thêm purchasing.order:create)');
