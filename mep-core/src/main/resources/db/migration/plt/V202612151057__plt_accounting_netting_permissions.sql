-- Quyền của chứng từ bù trừ công nợ ACC-NET (ADR 0034). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt
-- (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.netting:read',    'accounting', 'netting', 'read',    false, 'Xem chứng từ bù trừ công nợ'),
    (gen_random_uuid(), 'accounting.netting:create',  'accounting', 'netting', 'create',  false, 'Lập, sửa, trình, đảo chứng từ bù trừ công nợ'),
    (gen_random_uuid(), 'accounting.netting:approve', 'accounting', 'netting', 'approve', false, 'Duyệt hoặc trả về chứng từ bù trừ công nợ (duyệt đủ cấp thì ghi sổ)');
