-- Quyền của lát 3 GĐ 3 (thiết kế GĐ 3 mục 11): chứng từ giá thành và tiêu thức chia chi phí. Giá thành là số nhạy cảm như giá vốn.
-- Tenant đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'accounting.costing:read', 'accounting', 'costing', 'read', true, false, 'Xem giá thành và tiêu thức chia chi phí'),
    (gen_random_uuid(), 'accounting.costing:create', 'accounting', 'costing', 'create', false, false, 'Lập, tính lại, trình, đảo chứng từ giá thành; đặt tiêu thức chia chi phí'),
    (gen_random_uuid(), 'accounting.costing:approve', 'accounting', 'costing', 'approve', false, false, 'Duyệt, trả về chứng từ giá thành');
