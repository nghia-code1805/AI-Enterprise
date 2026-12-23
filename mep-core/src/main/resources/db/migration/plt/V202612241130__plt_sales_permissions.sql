-- Quyền của bán hàng lát 3 (GĐ 2, thiết kế GĐ 2 mục 6 và 11): bảng giá, báo giá, đơn bán, cài đặt bán hàng. Báo giá dùng chức
-- năng quote đã có từ GĐ 0 (sales.quote:create; thiết kế gọi là sales.quotation, lệch ghi ở thiết kế mục 17). Đơn bán đã có
-- read, create, approve từ GĐ 0; đóng đơn bán dùng hành động cancel. Hóa đơn bán và hàng trả lại thêm ở lát sau. Không quyền nào
-- nhạy cảm hay cần đăng nhập hai lớp. Tenant đã có phải giao tay quyền mới cho vai trò.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'sales.price-list:read',   'sales', 'price-list', 'read',    false, false, 'Xem bảng giá bán và giá gợi ý'),
    (gen_random_uuid(), 'sales.price-list:create', 'sales', 'price-list', 'create',  false, false, 'Lập bảng giá bán'),
    (gen_random_uuid(), 'sales.price-list:update', 'sales', 'price-list', 'update',  false, false, 'Sửa, ngừng dùng bảng giá bán'),
    (gen_random_uuid(), 'sales.quote:read',        'sales', 'quote',      'read',    false, false, 'Xem báo giá'),
    (gen_random_uuid(), 'sales.quote:approve',     'sales', 'quote',      'approve', false, false, 'Duyệt báo giá'),
    (gen_random_uuid(), 'sales.order:cancel',      'sales', 'order',      'cancel',  false, false, 'Đóng đơn bán đã duyệt (nhả giữ hàng, không giao thêm)'),
    (gen_random_uuid(), 'sales.setting:read',      'sales', 'setting',    'read',    false, false, 'Xem cài đặt bán hàng (mức chiết khấu tối đa)'),
    (gen_random_uuid(), 'sales.setting:update',    'sales', 'setting',    'update',  false, false, 'Sửa cài đặt bán hàng (mức chiết khấu tối đa)');

update plt.permission set description = 'Lập, sửa, trình báo giá' where code = 'sales.quote:create';
update plt.permission set description = 'Lập, sửa, trình đơn bán; lập đơn bán từ báo giá' where code = 'sales.order:create';
update plt.permission set description = 'Duyệt đơn bán (cả luồng vượt hạn mức công nợ hoặc chiết khấu)' where code = 'sales.order:approve';
