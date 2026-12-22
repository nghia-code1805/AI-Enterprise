-- Quyền của mua hàng (GĐ 2 lát 2, thiết kế GĐ 2 mục 5 và 11). Xem giá mua dùng quyền nhạy cảm purchasing.price:read đã có
-- từ GĐ 0 (thiết kế gọi là purchasing.purchase-price:read; lệch ghi ở thiết kế mục 16). Đóng đơn mua dùng hành động cancel.
-- Không quyền nào cần đăng nhập hai lớp. Tenant đã có phải giao tay quyền mới cho vai trò.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'purchasing.requisition:read',       'purchasing', 'requisition',      'read',    false, false, 'Xem đề nghị mua'),
    (gen_random_uuid(), 'purchasing.requisition:create',     'purchasing', 'requisition',      'create',  false, false, 'Lập, sửa, trình đề nghị mua'),
    (gen_random_uuid(), 'purchasing.requisition:approve',    'purchasing', 'requisition',      'approve', false, false, 'Duyệt đề nghị mua'),
    (gen_random_uuid(), 'purchasing.order:read',             'purchasing', 'order',            'read',    false, false, 'Xem đơn mua'),
    (gen_random_uuid(), 'purchasing.order:create',           'purchasing', 'order',            'create',  false, false, 'Lập, sửa, trình đơn mua; lập đơn mua từ đề nghị mua'),
    (gen_random_uuid(), 'purchasing.order:approve',          'purchasing', 'order',            'approve', false, false, 'Duyệt đơn mua theo hạn mức'),
    (gen_random_uuid(), 'purchasing.order:cancel',           'purchasing', 'order',            'cancel',  false, false, 'Đóng đơn mua đã duyệt (không nhận thêm hàng)'),
    (gen_random_uuid(), 'purchasing.supplier-invoice:read',  'purchasing', 'supplier-invoice', 'read',    false, false, 'Xem hóa đơn mua vào'),
    (gen_random_uuid(), 'purchasing.supplier-invoice:create','purchasing', 'supplier-invoice', 'create',  false, false, 'Lập, sửa, trình hóa đơn mua vào'),
    (gen_random_uuid(), 'purchasing.supplier-invoice:approve','purchasing','supplier-invoice', 'approve', false, false, 'Duyệt hóa đơn mua vào: điều chỉnh giá hàng nhập và ghi công nợ phải trả'),
    (gen_random_uuid(), 'purchasing.setting:read',           'purchasing', 'setting',          'read',    false, false, 'Xem cài đặt mua hàng (dung sai giá)'),
    (gen_random_uuid(), 'purchasing.setting:update',         'purchasing', 'setting',          'update',  false, false, 'Sửa cài đặt mua hàng (dung sai giá)');
