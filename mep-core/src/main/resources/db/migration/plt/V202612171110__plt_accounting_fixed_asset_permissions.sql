-- Quyền của tài sản cố định và khấu hao (ADR 0038). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt
-- (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.fixed-asset:read',         'accounting', 'fixed-asset',       'read',    false, 'Xem thẻ tài sản cố định'),
    (gen_random_uuid(), 'accounting.fixed-asset:update',       'accounting', 'fixed-asset',       'update',  false, 'Đổi tên, bộ phận sử dụng, tài khoản chi phí khấu hao của thẻ tài sản cố định'),
    (gen_random_uuid(), 'accounting.asset-acquisition:read',   'accounting', 'asset-acquisition', 'read',    false, 'Xem chứng từ ghi tăng tài sản cố định'),
    (gen_random_uuid(), 'accounting.asset-acquisition:create', 'accounting', 'asset-acquisition', 'create',  false, 'Lập, sửa, trình chứng từ ghi tăng tài sản cố định'),
    (gen_random_uuid(), 'accounting.asset-acquisition:approve','accounting', 'asset-acquisition', 'approve', false, 'Duyệt hoặc trả về chứng từ ghi tăng tài sản cố định (duyệt đủ cấp thì ghi sổ và tạo thẻ)'),
    (gen_random_uuid(), 'accounting.depreciation:read',        'accounting', 'depreciation',      'read',    false, 'Xem chứng từ chạy khấu hao'),
    (gen_random_uuid(), 'accounting.depreciation:create',      'accounting', 'depreciation',      'create',  false, 'Lập, tính lại, trình, đảo chứng từ chạy khấu hao'),
    (gen_random_uuid(), 'accounting.depreciation:approve',     'accounting', 'depreciation',      'approve', false, 'Duyệt hoặc trả về chứng từ chạy khấu hao (duyệt đủ cấp thì ghi sổ)');
