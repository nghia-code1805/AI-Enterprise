-- Quyền của bộ hạch toán theo sự kiện (ADR 0033) — dòng của module accounting trong danh mục global plt.permission.
-- Sửa quy tắc hạch toán quyết định tài khoản của mọi bút toán sinh từ sự kiện, và bỏ qua một sự kiện làm nghiệp vụ không bao giờ
-- vào sổ: ba quyền đó cần đăng nhập hai lớp (ADR 0023); bỏ qua còn là quyền nhạy cảm.
insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'accounting.posting-rule:read',    'accounting', 'posting-rule',  'read',   false, false, 'Xem quy tắc hạch toán'),
    (gen_random_uuid(), 'accounting.posting-rule:create',  'accounting', 'posting-rule',  'create', false, true,  'Thêm quy tắc hạch toán'),
    (gen_random_uuid(), 'accounting.posting-rule:update',  'accounting', 'posting-rule',  'update', false, true,  'Sửa, ngừng dùng, dùng lại quy tắc hạch toán'),
    (gen_random_uuid(), 'accounting.posting-event:read',   'accounting', 'posting-event', 'read',   false, false, 'Xem hàng đợi sự kiện hạch toán'),
    (gen_random_uuid(), 'accounting.posting-event:post',   'accounting', 'posting-event', 'post',   false, false, 'Hạch toán sự kiện (bộ hạch toán; kế toán hạch toán lại sự kiện lỗi)'),
    (gen_random_uuid(), 'accounting.posting-event:cancel', 'accounting', 'posting-event', 'cancel', true,  true,  'Bỏ qua sự kiện hạch toán lỗi (nghiệp vụ không vào sổ; bắt buộc ghi lý do)');
