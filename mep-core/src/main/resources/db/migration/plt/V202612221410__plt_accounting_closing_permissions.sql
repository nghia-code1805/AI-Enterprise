-- Quyền của kết chuyển xác định kết quả kinh doanh ACC-CLOSE (ADR 0042). plt.permission thuộc schema plt nên dòng quyền nằm ở
-- migration của plt (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.closing:read',    'accounting', 'closing', 'read',    false, 'Xem chứng từ kết chuyển xác định kết quả kinh doanh'),
    (gen_random_uuid(), 'accounting.closing:create',  'accounting', 'closing', 'create',  false, 'Lập, tính lại, trình, đảo chứng từ kết chuyển xác định kết quả kinh doanh'),
    (gen_random_uuid(), 'accounting.closing:approve', 'accounting', 'closing', 'approve', false, 'Duyệt hoặc trả về chứng từ kết chuyển xác định kết quả kinh doanh (duyệt đủ cấp thì ghi sổ)');
