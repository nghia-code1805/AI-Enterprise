-- Quyền của báo cáo tồn kho, sản xuất, dòng tiền (GĐ 5 lát 1a, thiết kế GĐ 5 mục 2.5). Giá trị tồn và chi phí nhân công cần thêm
-- inventory.cost:read. Trang tổng quan không có quyền riêng: mỗi phần theo quyền đọc của nhóm đó. Tenant đã có phải giao tay quyền.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'reporting.inventory:read', 'reporting', 'inventory', 'read', false, false, 'Xem vòng quay tồn kho và hàng chậm luân chuyển'),
    (gen_random_uuid(), 'reporting.inventory:export', 'reporting', 'inventory', 'export', false, false, 'Xuất báo cáo tồn kho ra Excel'),
    (gen_random_uuid(), 'reporting.production:read', 'reporting', 'production', 'read', false, false, 'Xem tỷ lệ phế phẩm, chi phí nhân công trên sản phẩm, hiệu suất thiết bị'),
    (gen_random_uuid(), 'reporting.production:export', 'reporting', 'production', 'export', false, false, 'Xuất báo cáo sản xuất ra Excel'),
    (gen_random_uuid(), 'reporting.cash:read', 'reporting', 'cash', 'read', false, false, 'Xem dòng tiền và dự kiến thu, chi'),
    (gen_random_uuid(), 'reporting.cash:export', 'reporting', 'cash', 'export', false, false, 'Xuất báo cáo dòng tiền ra Excel');
