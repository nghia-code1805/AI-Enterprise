-- Quyền của dữ liệu chủ lát 2 (ADR 0028): khách hàng và nhà cung cấp, kèm quyền duyệt. plt.permission thuộc schema plt nên dòng
-- quyền nằm ở migration của plt, không ở thư mục md (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'masterdata.customer:read',    'masterdata', 'customer', 'read',    false, 'Xem khách hàng'),
    (gen_random_uuid(), 'masterdata.customer:create',  'masterdata', 'customer', 'create',  false, 'Thêm khách hàng (chờ duyệt)'),
    (gen_random_uuid(), 'masterdata.customer:update',  'masterdata', 'customer', 'update',  false, 'Sửa, ngừng dùng và dùng lại khách hàng'),
    (gen_random_uuid(), 'masterdata.customer:approve', 'masterdata', 'customer', 'approve', false, 'Duyệt khách hàng mới (khác người tạo và người sửa cuối)'),
    (gen_random_uuid(), 'masterdata.supplier:read',    'masterdata', 'supplier', 'read',    false, 'Xem nhà cung cấp'),
    (gen_random_uuid(), 'masterdata.supplier:create',  'masterdata', 'supplier', 'create',  false, 'Thêm nhà cung cấp (chờ duyệt)'),
    (gen_random_uuid(), 'masterdata.supplier:update',  'masterdata', 'supplier', 'update',  false, 'Sửa, ngừng dùng và dùng lại nhà cung cấp'),
    (gen_random_uuid(), 'masterdata.supplier:approve', 'masterdata', 'supplier', 'approve', false, 'Duyệt nhà cung cấp mới (khác người tạo và người sửa cuối)');
