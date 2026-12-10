-- Quyền của mặt hàng và quy đổi đơn vị tính (ADR 0028, lát 3); không nhạy cảm.
insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'masterdata.item:read',            'masterdata', 'item',           'read',   false, 'Xem mặt hàng'),
    (gen_random_uuid(), 'masterdata.item:create',          'masterdata', 'item',           'create', false, 'Thêm mặt hàng'),
    (gen_random_uuid(), 'masterdata.item:update',          'masterdata', 'item',           'update', false, 'Sửa, ngừng dùng mặt hàng'),
    (gen_random_uuid(), 'masterdata.uom-conversion:read',  'masterdata', 'uom-conversion', 'read',   false, 'Xem quy đổi đơn vị tính'),
    (gen_random_uuid(), 'masterdata.uom-conversion:create','masterdata', 'uom-conversion', 'create', false, 'Thêm quy đổi đơn vị tính'),
    (gen_random_uuid(), 'masterdata.uom-conversion:update','masterdata', 'uom-conversion', 'update', false, 'Ngừng dùng, bật lại quy đổi đơn vị tính');
