-- Quyền của lát 0 GĐ 4 (thiết kế GĐ 4 mục 9, ADR 0056): dữ liệu cá nhân, tài khoản nhận lương, người phụ thuộc, hợp đồng. Tenant đã có
-- phải tạo tay vai trò "Trưởng phòng nhân sự" và giao tay quyền.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'hr.employee-private:read', 'hr', 'employee-private', 'read', true, false, 'Xem dữ liệu cá nhân của nhân viên (giấy tờ, mã số thuế, số BHXH, liên hệ)'),
    (gen_random_uuid(), 'hr.employee-private:update', 'hr', 'employee-private', 'update', true, true, 'Khai và sửa dữ liệu cá nhân của nhân viên'),
    (gen_random_uuid(), 'hr.employee-bank-account:read', 'hr', 'employee-bank-account', 'read', true, false, 'Xem tài khoản nhận lương của nhân viên'),
    (gen_random_uuid(), 'hr.employee-bank-account:update', 'hr', 'employee-bank-account', 'update', true, true, 'Thêm, sửa, ngừng dùng tài khoản nhận lương của nhân viên'),
    (gen_random_uuid(), 'hr.dependent:read', 'hr', 'dependent', 'read', false, false, 'Xem người phụ thuộc (mã số thuế và giấy tờ cần thêm hr.employee-private:read)'),
    (gen_random_uuid(), 'hr.dependent:update', 'hr', 'dependent', 'update', false, false, 'Thêm, sửa, xóa người phụ thuộc'),
    (gen_random_uuid(), 'hr.contract:read', 'hr', 'contract', 'read', false, false, 'Xem hợp đồng lao động (mức lương cần thêm hr.salary:read)'),
    (gen_random_uuid(), 'hr.contract:create', 'hr', 'contract', 'create', true, true, 'Lập, sửa, trình hợp đồng và phụ lục'),
    (gen_random_uuid(), 'hr.contract:approve', 'hr', 'contract', 'approve', true, true, 'Duyệt, trả về hợp đồng và phụ lục');

-- Vùng tạm của khung nhập giữ nguyên nội dung tệp (giấy tờ, số tài khoản, lương) tới khi ghi chính thức hoặc hủy: role báo cáo không đọc.
revoke select on plt.import_row from mep_readonly;
