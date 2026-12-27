-- Quyền của chứng từ ghi giảm tài sản và chi phí 242 (ADR 0070). Tenant đã có phải giao tay quyền mới cho vai trò.
insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'accounting.asset-disposal:read',    'accounting', 'asset-disposal', 'read',    false, false, 'Xem chứng từ ghi giảm tài sản và chi phí chờ phân bổ'),
    (gen_random_uuid(), 'accounting.asset-disposal:create',  'accounting', 'asset-disposal', 'create',  false, false, 'Lập, sửa, trình và đảo chứng từ ghi giảm tài sản và chi phí chờ phân bổ'),
    (gen_random_uuid(), 'accounting.asset-disposal:approve', 'accounting', 'asset-disposal', 'approve', false, false, 'Duyệt chứng từ ghi giảm tài sản và chi phí chờ phân bổ');
