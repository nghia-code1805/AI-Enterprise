-- Quyền của báo cáo doanh thu, lãi gộp (GĐ 5 lát 0b, thiết kế GĐ 5 mục 2.5). Giá vốn vẫn cần thêm inventory.cost:read.
-- Tenant đã có phải giao tay quyền.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'reporting.sales:read', 'reporting', 'sales', 'read', false, false, 'Xem báo cáo doanh thu, lãi gộp và đối chiếu với sổ cái'),
    (gen_random_uuid(), 'reporting.sales:export', 'reporting', 'sales', 'export', false, false, 'Xuất báo cáo doanh thu, lãi gộp ra Excel');
