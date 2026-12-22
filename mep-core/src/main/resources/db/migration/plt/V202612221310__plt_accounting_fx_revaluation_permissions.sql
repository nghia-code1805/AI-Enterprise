-- Quyền của đánh giá lại số dư ngoại tệ ACC-FX (ADR 0041, bước 4c). plt.permission thuộc schema plt nên dòng quyền nằm ở migration
-- của plt (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.fx-revaluation:read',    'accounting', 'fx-revaluation', 'read',    false, 'Xem chứng từ đánh giá lại số dư ngoại tệ'),
    (gen_random_uuid(), 'accounting.fx-revaluation:create',  'accounting', 'fx-revaluation', 'create',  false, 'Lập, tính lại, trình, đảo chứng từ đánh giá lại số dư ngoại tệ'),
    (gen_random_uuid(), 'accounting.fx-revaluation:approve', 'accounting', 'fx-revaluation', 'approve', false, 'Duyệt hoặc trả về chứng từ đánh giá lại số dư ngoại tệ (duyệt đủ cấp thì ghi sổ)');
