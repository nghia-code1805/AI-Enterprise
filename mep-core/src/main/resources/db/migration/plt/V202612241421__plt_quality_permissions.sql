-- Quyền của lát 5 GĐ 3 (thiết kế GĐ 3 mục 11): chất lượng. Không quyền nào nhạy cảm hay cần đăng nhập hai lớp. Tenant đã có phải tạo tay
-- vai trò "Nhân viên chất lượng" và giao tay quyền.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'quality.inspection-plan:read', 'quality', 'inspection-plan', 'read', false, false, 'Xem tiêu chuẩn kiểm tra'),
    (gen_random_uuid(), 'quality.inspection-plan:create', 'quality', 'inspection-plan', 'create', false, false, 'Lập tiêu chuẩn kiểm tra'),
    (gen_random_uuid(), 'quality.inspection-plan:update', 'quality', 'inspection-plan', 'update', false, false, 'Sửa, xóa bản nháp, đưa vào dùng và ngừng dùng tiêu chuẩn kiểm tra'),
    (gen_random_uuid(), 'quality.inspection:read', 'quality', 'inspection', 'read', false, false, 'Xem phiếu kiểm tra'),
    (gen_random_uuid(), 'quality.inspection:create', 'quality', 'inspection', 'create', false, false, 'Lập phiếu kiểm tra'),
    (gen_random_uuid(), 'quality.inspection:update', 'quality', 'inspection', 'update', false, false, 'Ghi kết quả, kết luận, xóa phiếu kiểm tra nháp'),
    (gen_random_uuid(), 'quality.ncr:read', 'quality', 'ncr', 'read', false, false, 'Xem phiếu xử lý hàng không phù hợp (NCR)'),
    (gen_random_uuid(), 'quality.ncr:create', 'quality', 'ncr', 'create', false, false, 'Lập, sửa, trình NCR'),
    (gen_random_uuid(), 'quality.ncr:approve', 'quality', 'ncr', 'approve', false, false, 'Duyệt cách xử lý, trả về NCR');
