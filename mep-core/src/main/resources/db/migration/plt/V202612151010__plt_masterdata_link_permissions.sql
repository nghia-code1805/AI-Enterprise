-- Quyền của liên kết bù trừ khách hàng – nhà cung cấp (ADR 0028, mục "Cập nhật 2026-12-15"). plt.permission thuộc schema plt nên
-- dòng quyền nằm ở migration của plt (.claude/rules/flyway-migrations.md, "Chỉ chạm schema của thư mục mình").

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'masterdata.customer-supplier-link:read',    'masterdata', 'customer-supplier-link', 'read',    false, 'Xem liên kết bù trừ và gợi ý liên kết'),
    (gen_random_uuid(), 'masterdata.customer-supplier-link:create',  'masterdata', 'customer-supplier-link', 'create',  false, 'Đề nghị liên kết bù trừ (chờ duyệt)'),
    (gen_random_uuid(), 'masterdata.customer-supplier-link:approve', 'masterdata', 'customer-supplier-link', 'approve', false, 'Duyệt liên kết bù trừ (khác người đề nghị)'),
    (gen_random_uuid(), 'masterdata.customer-supplier-link:update',  'masterdata', 'customer-supplier-link', 'update',  false, 'Ngừng liên kết bù trừ đang hiệu lực'),
    (gen_random_uuid(), 'masterdata.customer-supplier-link:cancel',  'masterdata', 'customer-supplier-link', 'cancel',  false, 'Hủy đề nghị liên kết bù trừ chưa duyệt');
