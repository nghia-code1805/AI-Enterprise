-- Quyền của tài khoản ngân hàng đối tác và phiếu chi (ADR 0036). plt.permission thuộc schema plt nên dòng quyền nằm ở
-- migration của plt (.claude/rules/flyway-migrations.md). masterdata.supplier-bank-account:update đã có từ migration đầu của plt.
-- Đọc tài khoản ngân hàng nhà cung cấp là quyền nhạy cảm (nơi tiền trả đi). Duyệt chi là chức năng duyệt chi đầu tiên nên bắt đăng nhập
-- hai lớp ngay cùng migration thêm quyền (ADR 0023, mục 2 và 4).

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'masterdata.supplier-bank-account:read',  'masterdata', 'supplier-bank-account', 'read',    true,  'Xem tài khoản ngân hàng của nhà cung cấp'),
    (gen_random_uuid(), 'masterdata.customer-bank-account:read',  'masterdata', 'customer-bank-account', 'read',    false, 'Xem tài khoản ngân hàng của khách hàng'),
    (gen_random_uuid(), 'masterdata.customer-bank-account:update','masterdata', 'customer-bank-account', 'update',  false, 'Thêm, sửa, ngừng dùng tài khoản ngân hàng của khách hàng'),
    (gen_random_uuid(), 'finance.payment:read',                   'finance',    'payment',               'read',    false, 'Xem phiếu chi'),
    (gen_random_uuid(), 'finance.payment:create',                 'finance',    'payment',               'create',  false, 'Lập (đề nghị chi), sửa, trình, xóa nháp phiếu chi'),
    (gen_random_uuid(), 'finance.payment:approve',                'finance',    'payment',               'approve', false, 'Duyệt hoặc trả về phiếu chi (duyệt đủ cấp thì phát sự kiện FIN-PAY để hạch toán)');

update plt.permission set requires_mfa = true where code = 'finance.payment:approve';
