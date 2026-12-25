-- Quyền của lệnh chuyển tiền (ADR 0061, GĐ 5 lát 2b). Tenant đã có phải giao tay.
-- Tệp chứa đủ số tài khoản nhận nên quyền xuất là nhạy cảm và cần đăng nhập hai lớp; hủy lệnh đã xuất mở đường trả lần hai nên cũng cần.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'finance.transfer-order:read', 'finance', 'transfer-order', 'read', false, false, 'Xem lệnh chuyển tiền'),
    (gen_random_uuid(), 'finance.transfer-order:create', 'finance', 'transfer-order', 'create', false, false, 'Lập lệnh chuyển tiền, hủy lệnh chưa xuất'),
    (gen_random_uuid(), 'finance.transfer-order:export', 'finance', 'transfer-order', 'export', true, true, 'Xuất tệp chuyển tiền có đủ số tài khoản nhận'),
    (gen_random_uuid(), 'finance.transfer-order:cancel', 'finance', 'transfer-order', 'cancel', false, true, 'Hủy lệnh chuyển tiền đã xuất, ghi phiếu ngân hàng chưa trả');
