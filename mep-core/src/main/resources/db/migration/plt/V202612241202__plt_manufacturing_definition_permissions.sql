-- Quyền của lát 0 GĐ 3 (thiết kế GĐ 3 mục 11): nhân viên, định mức sản xuất. Giá kế hoạch là quyền nhạy cảm vì lộ giá vốn. Không quyền nào
-- cần đăng nhập hai lớp. Tenant đã có phải giao tay quyền mới cho vai trò.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'hr.employee:read', 'hr', 'employee', 'read', false, false, 'Xem nhân viên'),
    (gen_random_uuid(), 'hr.employee:create', 'hr', 'employee', 'create', false, false, 'Tạo nhân viên'),
    (gen_random_uuid(), 'hr.employee:update', 'hr', 'employee', 'update', false, false, 'Sửa, ngừng dùng nhân viên'),
    (gen_random_uuid(), 'manufacturing.work-center:read', 'manufacturing', 'work-center', 'read', false, false, 'Xem trung tâm công việc'),
    (gen_random_uuid(), 'manufacturing.work-center:create', 'manufacturing', 'work-center', 'create', false, false, 'Tạo trung tâm công việc'),
    (gen_random_uuid(), 'manufacturing.work-center:update', 'manufacturing', 'work-center', 'update', false, false, 'Sửa, ngừng dùng trung tâm công việc'),
    (gen_random_uuid(), 'manufacturing.bom:read', 'manufacturing', 'bom', 'read', false, false, 'Xem định mức vật tư (BOM)'),
    (gen_random_uuid(), 'manufacturing.bom:create', 'manufacturing', 'bom', 'create', false, false, 'Lập và chép phiên bản BOM'),
    (gen_random_uuid(), 'manufacturing.bom:update', 'manufacturing', 'bom', 'update', false, false, 'Sửa, xóa bản nháp, đưa vào dùng và ngừng dùng BOM'),
    (gen_random_uuid(), 'manufacturing.routing:read', 'manufacturing', 'routing', 'read', false, false, 'Xem quy trình công đoạn (routing)'),
    (gen_random_uuid(), 'manufacturing.routing:create', 'manufacturing', 'routing', 'create', false, false, 'Lập và chép phiên bản routing'),
    (gen_random_uuid(), 'manufacturing.routing:update', 'manufacturing', 'routing', 'update', false, false, 'Sửa, xóa bản nháp, đưa vào dùng và ngừng dùng routing'),
    (gen_random_uuid(), 'manufacturing.plan:read', 'manufacturing', 'plan', 'read', false, false, 'Xem kế hoạch sản xuất, thông số hoạch định'),
    (gen_random_uuid(), 'manufacturing.plan:create', 'manufacturing', 'plan', 'create', false, false, 'Lập kế hoạch sản xuất, thông số hoạch định'),
    (gen_random_uuid(), 'manufacturing.plan:update', 'manufacturing', 'plan', 'update', false, false, 'Sửa kế hoạch sản xuất, thông số hoạch định'),
    (gen_random_uuid(), 'manufacturing.planned-cost:read', 'manufacturing', 'planned-cost', 'read', true, false, 'Xem giá kế hoạch của sản phẩm'),
    (gen_random_uuid(), 'manufacturing.planned-cost:create', 'manufacturing', 'planned-cost', 'create', true, false, 'Nhập giá kế hoạch của sản phẩm');
