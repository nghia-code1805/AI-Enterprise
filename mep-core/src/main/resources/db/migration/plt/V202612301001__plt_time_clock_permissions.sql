-- Quyền của chấm công từ lượt quẹt thẻ (ADR 0062, GĐ 5 lát 3). Tenant đã có phải giao tay.
-- Ai cấp được khóa máy thì gửi được lượt quẹt mang tên máy, nên khai và sửa máy cần đăng nhập hai lớp.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'hr.time-clock:read', 'hr', 'time-clock', 'read', false, false, 'Xem máy chấm công'),
    (gen_random_uuid(), 'hr.time-clock:create', 'hr', 'time-clock', 'create', false, true, 'Khai máy chấm công'),
    (gen_random_uuid(), 'hr.time-clock:update', 'hr', 'time-clock', 'update', false, true, 'Sửa, ngừng dùng máy chấm công, cấp khóa cho máy'),
    (gen_random_uuid(), 'hr.time-card:read', 'hr', 'time-card', 'read', false, false, 'Xem thẻ chấm công của nhân viên'),
    (gen_random_uuid(), 'hr.time-card:create', 'hr', 'time-card', 'create', false, false, 'Gán thẻ chấm công'),
    (gen_random_uuid(), 'hr.time-card:update', 'hr', 'time-card', 'update', false, false, 'Sửa, đóng, xóa thẻ chấm công'),
    (gen_random_uuid(), 'hr.shift-assignment:read', 'hr', 'shift-assignment', 'read', false, false, 'Xem phân ca'),
    (gen_random_uuid(), 'hr.shift-assignment:create', 'hr', 'shift-assignment', 'create', false, false, 'Phân ca'),
    (gen_random_uuid(), 'hr.shift-assignment:update', 'hr', 'shift-assignment', 'update', false, false, 'Sửa, xóa phân ca'),
    (gen_random_uuid(), 'hr.time-punch:read', 'hr', 'time-punch', 'read', true, false, 'Xem lượt quẹt thẻ'),
    (gen_random_uuid(), 'hr.time-punch:create', 'hr', 'time-punch', 'create', false, false, 'Nạp tệp lượt quẹt, bổ sung lượt quẹt'),
    (gen_random_uuid(), 'hr.time-punch:cancel', 'hr', 'time-punch', 'cancel', false, false, 'Loại bỏ lượt quẹt');
