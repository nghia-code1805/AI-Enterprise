-- Quyền của chi phí chờ phân bổ và chạy phân bổ (ADR 0039). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt
-- (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.deferred-expense:read',          'accounting', 'deferred-expense',   'read',    false, 'Xem thẻ chi phí chờ phân bổ'),
    (gen_random_uuid(), 'accounting.deferred-expense:update',        'accounting', 'deferred-expense',   'update',  false, 'Đổi tên, bộ phận chịu chi phí, tài khoản chi phí của thẻ chi phí chờ phân bổ'),
    (gen_random_uuid(), 'accounting.expense-recognition:read',       'accounting', 'expense-recognition', 'read',    false, 'Xem chứng từ ghi nhận chi phí chờ phân bổ'),
    (gen_random_uuid(), 'accounting.expense-recognition:create',     'accounting', 'expense-recognition', 'create',  false, 'Lập, sửa, trình chứng từ ghi nhận chi phí chờ phân bổ'),
    (gen_random_uuid(), 'accounting.expense-recognition:approve',    'accounting', 'expense-recognition', 'approve', false, 'Duyệt hoặc trả về chứng từ ghi nhận chi phí chờ phân bổ (duyệt đủ cấp thì ghi sổ và tạo thẻ)'),
    (gen_random_uuid(), 'accounting.allocation:read',                'accounting', 'allocation',         'read',    false, 'Xem chứng từ chạy phân bổ chi phí chờ phân bổ'),
    (gen_random_uuid(), 'accounting.allocation:create',              'accounting', 'allocation',         'create',  false, 'Lập, tính lại, trình, đảo chứng từ chạy phân bổ'),
    (gen_random_uuid(), 'accounting.allocation:approve',             'accounting', 'allocation',         'approve', false, 'Duyệt hoặc trả về chứng từ chạy phân bổ (duyệt đủ cấp thì ghi sổ)');
