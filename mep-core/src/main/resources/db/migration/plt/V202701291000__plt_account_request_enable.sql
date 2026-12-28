-- Yêu cầu mở lại tài khoản đã khóa (ADR 0024, mục "Cập nhật 2026-12-28"): cùng hình dạng với yêu cầu khóa, chỉ mang id hồ sơ.
-- Các hàm SECURITY DEFINER của hàng đợi không đổi: chúng chỉ phân biệt loại qua ràng buộc keycloak_sub của CREATE_USER.

alter table plt.account_request
    drop constraint account_request_type_ck,
    drop constraint account_request_shape_ck;

alter table plt.account_request
    add constraint account_request_type_ck check (request_type in ('CREATE_USER', 'DISABLE_USER', 'ENABLE_USER')),
    add constraint account_request_shape_ck check (
        (request_type = 'CREATE_USER' and username is not null and email is not null and display_name is not null and user_id is null)
        or (request_type in ('DISABLE_USER', 'ENABLE_USER') and user_id is not null and username is null and email is null
            and display_name is null));

-- Một yêu cầu mở lại đang chờ cho mỗi người dùng.
create unique index account_request_open_enable_uq
    on plt.account_request (tenant_id, user_id)
    where request_type = 'ENABLE_USER' and status in ('PENDING', 'CLAIMED');

comment on column plt.account_request.request_type is 'CREATE_USER: tạo tài khoản mới (username, email, display_name); DISABLE_USER: khóa tài khoản của hồ sơ user_id (hồ sơ đã được đặt DISABLED ngay lúc gửi); ENABLE_USER: mở lại tài khoản của hồ sơ user_id (hồ sơ đã được đặt ACTIVE ngay lúc gửi)';
