-- Quyền chuyển ô và cấu hình mặt hàng theo kho (GĐ 5 lát 5a). Tenant đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'inventory.bin-transfer:read', 'inventory', 'bin-transfer', 'read', false, false, 'Xem các lần chuyển ô trong kho'),
    (gen_random_uuid(), 'inventory.bin-transfer:create', 'inventory', 'bin-transfer', 'create', false, false, 'Chuyển hàng giữa các ô của một kho'),
    (gen_random_uuid(), 'inventory.item-setting:read', 'inventory', 'item-setting', 'read', false, false, 'Xem ô cố định và tồn tối thiểu theo kho'),
    (gen_random_uuid(), 'inventory.item-setting:update', 'inventory', 'item-setting', 'update', false, false, 'Khai ô cố định và tồn tối thiểu theo kho');
