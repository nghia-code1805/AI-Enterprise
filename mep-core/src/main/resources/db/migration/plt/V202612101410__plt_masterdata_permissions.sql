-- Quyền của dữ liệu chủ lát 1 (ADR 0028): tổ chức, đơn vị tính, kho, vị trí. plt.permission thuộc schema plt nên dòng quyền
-- nằm ở migration của plt, không ở thư mục md (docs: .claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'masterdata.org-unit:read',   'masterdata', 'org-unit',  'read',   false, 'Xem cơ cấu tổ chức'),
    (gen_random_uuid(), 'masterdata.org-unit:create', 'masterdata', 'org-unit',  'create', false, 'Thêm đơn vị tổ chức'),
    (gen_random_uuid(), 'masterdata.org-unit:update', 'masterdata', 'org-unit',  'update', false, 'Sửa, chuyển cha, ngừng dùng đơn vị tổ chức'),
    (gen_random_uuid(), 'masterdata.uom:read',        'masterdata', 'uom',       'read',   false, 'Xem đơn vị tính'),
    (gen_random_uuid(), 'masterdata.uom:create',      'masterdata', 'uom',       'create', false, 'Thêm đơn vị tính'),
    (gen_random_uuid(), 'masterdata.uom:update',      'masterdata', 'uom',       'update', false, 'Sửa, ngừng dùng đơn vị tính'),
    (gen_random_uuid(), 'masterdata.warehouse:read',  'masterdata', 'warehouse', 'read',   false, 'Xem kho'),
    (gen_random_uuid(), 'masterdata.warehouse:create','masterdata', 'warehouse', 'create', false, 'Thêm kho'),
    (gen_random_uuid(), 'masterdata.warehouse:update','masterdata', 'warehouse', 'update', false, 'Sửa, ngừng dùng kho'),
    (gen_random_uuid(), 'masterdata.location:read',   'masterdata', 'location',  'read',   false, 'Xem vị trí trong kho'),
    (gen_random_uuid(), 'masterdata.location:create', 'masterdata', 'location',  'create', false, 'Thêm vị trí trong kho'),
    (gen_random_uuid(), 'masterdata.location:update', 'masterdata', 'location',  'update', false, 'Sửa, chuyển cha, ngừng dùng vị trí trong kho');
