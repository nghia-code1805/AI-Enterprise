-- Quyền xem và xuất sổ kế toán theo mẫu Thông tư 99/2025/TT-BTC (GĐ 5 lát 1b, thiết kế GĐ 5 mục 10). Tenant đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'accounting.ledger-book:read', 'accounting', 'ledger-book', 'read', false, false, 'Xem sổ kế toán: Nhật ký chung, Sổ Cái, bảng cân đối số phát sinh, sổ chi tiết'),
    (gen_random_uuid(), 'accounting.ledger-book:export', 'accounting', 'ledger-book', 'export', false, false, 'Xuất sổ kế toán ra PDF và Excel');
