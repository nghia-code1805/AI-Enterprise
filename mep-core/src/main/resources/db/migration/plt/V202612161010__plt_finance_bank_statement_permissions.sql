-- Quyền của sao kê ngân hàng (ADR 0037). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt
-- (.claude/rules/flyway-migrations.md). Nhập sao kê, khớp và bỏ qua dòng không tạo bút toán nên không bắt đăng nhập hai lớp.

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'finance.bank-statement:read',   'finance', 'bank-statement', 'read',   false, 'Xem sao kê ngân hàng, dòng sao kê và gợi ý khớp'),
    (gen_random_uuid(), 'finance.bank-statement:create', 'finance', 'bank-statement', 'create', false, 'Nhập sao kê ngân hàng'),
    (gen_random_uuid(), 'finance.bank-statement:update', 'finance', 'bank-statement', 'update', false, 'Khớp dòng sao kê với phiếu thu, phiếu chi; bỏ qua hoặc bỏ khớp dòng');
