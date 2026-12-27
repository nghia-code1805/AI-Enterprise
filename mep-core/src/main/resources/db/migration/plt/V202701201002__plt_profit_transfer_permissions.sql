-- Quyền của chứng từ chuyển lợi nhuận đầu năm (ADR 0071). Tenant đã có phải giao tay quyền mới cho vai trò.
insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'accounting.profit-transfer:read',    'accounting', 'profit-transfer', 'read',    false, false, 'Xem chứng từ chuyển lợi nhuận đầu năm'),
    (gen_random_uuid(), 'accounting.profit-transfer:create',  'accounting', 'profit-transfer', 'create',  false, false, 'Lập, tính lại, trình và đảo chứng từ chuyển lợi nhuận đầu năm'),
    (gen_random_uuid(), 'accounting.profit-transfer:approve', 'accounting', 'profit-transfer', 'approve', false, false, 'Duyệt chứng từ chuyển lợi nhuận đầu năm');
