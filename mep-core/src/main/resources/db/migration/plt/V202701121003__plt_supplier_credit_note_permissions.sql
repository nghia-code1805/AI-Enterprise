-- Quyền của chứng từ giảm công nợ nhà cung cấp (ADR 0068). Tenant đã có phải giao tay quyền mới cho vai trò.
insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'purchasing.supplier-credit-note:read',    'purchasing', 'supplier-credit-note', 'read',    false, false, 'Xem chứng từ giảm công nợ nhà cung cấp'),
    (gen_random_uuid(), 'purchasing.supplier-credit-note:create',  'purchasing', 'supplier-credit-note', 'create',  false, false, 'Lập, sửa, trình và đảo chứng từ giảm công nợ nhà cung cấp'),
    (gen_random_uuid(), 'purchasing.supplier-credit-note:approve', 'purchasing', 'supplier-credit-note', 'approve', false, false, 'Duyệt chứng từ giảm công nợ nhà cung cấp');
