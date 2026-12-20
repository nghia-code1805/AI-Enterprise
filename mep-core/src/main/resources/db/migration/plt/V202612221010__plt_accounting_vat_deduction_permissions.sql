-- Quyền của khấu trừ thuế GTGT ACC-VAT (ADR 0040). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt
-- (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.vat-deduction:read',    'accounting', 'vat-deduction', 'read',    false, 'Xem chứng từ khấu trừ thuế GTGT'),
    (gen_random_uuid(), 'accounting.vat-deduction:create',  'accounting', 'vat-deduction', 'create',  false, 'Lập, tính lại, trình, đảo chứng từ khấu trừ thuế GTGT'),
    (gen_random_uuid(), 'accounting.vat-deduction:approve', 'accounting', 'vat-deduction', 'approve', false, 'Duyệt hoặc trả về chứng từ khấu trừ thuế GTGT (duyệt đủ cấp thì ghi sổ)');
