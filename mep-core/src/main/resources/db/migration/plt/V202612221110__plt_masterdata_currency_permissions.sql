-- Quyền của ngoại tệ và tỷ giá (ADR 0041). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt.

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'masterdata.currency:read',        'masterdata', 'currency',      'read',   false, 'Xem danh mục ngoại tệ'),
    (gen_random_uuid(), 'masterdata.currency:create',      'masterdata', 'currency',      'create', false, 'Thêm ngoại tệ'),
    (gen_random_uuid(), 'masterdata.currency:update',      'masterdata', 'currency',      'update', false, 'Sửa tên, ngừng dùng hoặc dùng lại ngoại tệ'),
    (gen_random_uuid(), 'masterdata.exchange-rate:read',   'masterdata', 'exchange-rate', 'read',   false, 'Xem tỷ giá'),
    (gen_random_uuid(), 'masterdata.exchange-rate:create', 'masterdata', 'exchange-rate', 'create', false, 'Nhập tỷ giá (chỉ thêm, không sửa)');
