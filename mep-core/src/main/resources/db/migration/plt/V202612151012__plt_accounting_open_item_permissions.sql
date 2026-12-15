-- Quyền của công nợ mở và khớp công nợ (ADR 0034). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt
-- (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.open-item:read',   'accounting', 'open-item', 'read',   false, 'Xem công nợ mở và các lần khớp'),
    (gen_random_uuid(), 'accounting.open-item:update', 'accounting', 'open-item', 'update', false, 'Khớp công nợ bằng tay'),
    (gen_random_uuid(), 'accounting.open-item:cancel', 'accounting', 'open-item', 'cancel', false, 'Hủy lần khớp công nợ (kèm lý do)');
