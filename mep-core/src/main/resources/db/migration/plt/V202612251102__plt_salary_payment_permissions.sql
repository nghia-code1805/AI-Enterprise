-- Quyền của lát 5 GĐ 4 (thiết kế GĐ 4 mục 9): tạm ứng lương, đối chiếu lương với sổ cái. Tenant đã có phải giao tay quyền.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'hr.salary-advance:read', 'hr', 'salary-advance', 'read', false, false, 'Xem tạm ứng lương, không gồm số tiền từng người'),
    (gen_random_uuid(), 'hr.salary-advance:create', 'hr', 'salary-advance', 'create', false, false, 'Lập, sửa, trình tạm ứng lương'),
    (gen_random_uuid(), 'hr.salary-advance:approve', 'hr', 'salary-advance', 'approve', false, false, 'Duyệt, trả về tạm ứng lương'),
    (gen_random_uuid(), 'accounting.payroll-reconciliation:read', 'accounting', 'payroll-reconciliation', 'read', false, false, 'Đối chiếu số phải trả lương, bảo hiểm, thuế với sổ cái');
