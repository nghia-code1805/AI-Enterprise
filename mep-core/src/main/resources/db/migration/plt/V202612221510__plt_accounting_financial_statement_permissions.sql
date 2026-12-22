-- Quyền của báo cáo tài chính B01, B02, B03 (ADR 0043). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt
-- (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.financial-statement:read',   'accounting', 'financial-statement', 'read',   false, 'Xem báo cáo tình hình tài chính, kết quả kinh doanh, lưu chuyển tiền tệ'),
    (gen_random_uuid(), 'accounting.financial-statement:export', 'accounting', 'financial-statement', 'export', false, 'Xuất báo cáo tài chính ra PDF hoặc Excel');
