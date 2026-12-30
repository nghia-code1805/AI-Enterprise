-- Quyền lập phiếu thu vào tài khoản ngân hàng, cho người đối chiếu sao kê (thiết kế giao diện C3, TK-285). Tiền mặt vẫn cần
-- finance.receipt:create. Doanh nghiệp đã có phải giao tay.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'finance.bank-receipt:create', 'finance', 'bank-receipt', 'create', false, false, 'Lập, sửa, trình, đảo phiếu thu vào tài khoản ngân hàng');
