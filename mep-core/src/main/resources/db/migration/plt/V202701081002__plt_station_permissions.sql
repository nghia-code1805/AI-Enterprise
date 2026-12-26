-- Quyền của trạm xưởng (ADR 0066, GĐ 5 lát 7). Tenant đã có phải giao tay và tạo tay vai trò "Trạm máy".
-- Khai trạm là chọn tài khoản nào ghi được việc của xưởng; cấp PIN là ghi được sản lượng mang tên người khác: đều cần đăng nhập hai lớp.

insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'manufacturing.station:read', 'manufacturing', 'station', 'read', false, false, 'Xem trạm xưởng'),
    (gen_random_uuid(), 'manufacturing.station:create', 'manufacturing', 'station', 'create', false, true, 'Khai trạm xưởng'),
    (gen_random_uuid(), 'manufacturing.station:update', 'manufacturing', 'station', 'update', false, true, 'Sửa, ngừng dùng trạm xưởng'),
    (gen_random_uuid(), 'manufacturing.station-work:read', 'manufacturing', 'station-work', 'read', false, false, 'Xem việc đang chờ ở trạm (tài khoản của trạm)'),
    (gen_random_uuid(), 'manufacturing.station-work:create', 'manufacturing', 'station-work', 'create', false, false, 'Nhận diện công nhân và ghi việc ở trạm (tài khoản của trạm)'),
    (gen_random_uuid(), 'hr.employee-pin:update', 'hr', 'employee-pin', 'update', true, true, 'Cấp và thu hồi PIN của công nhân');
