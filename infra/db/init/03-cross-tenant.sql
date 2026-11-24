-- Tạo role mep_cross_tenant và thu quyền mặc định của PUBLIC trên database hiện tại (ADR 0016).
-- Chạy bằng superuser của image postgres (docker-entrypoint-initdb.d) hoặc của Testcontainers, sau 01-roles.sql
-- (cần role mep_owner); chạy lại không lỗi. Volume dev tạo trước M5 chạy tay bằng psql -d mep (xem CLAUDE.md, mục Lệnh).
--   mep_cross_tenant : chủ của các hàm SECURITY DEFINER đa tenant (dọn bảng, liệt kê sự kiện outbox của mọi tenant).
--
-- Mọi bảng có tenant_id bật FORCE ROW LEVEL SECURITY nên chủ bảng (mep_owner) cũng chỉ thấy dòng của tenant đang đặt trong
-- phiên; chỉ role có BYPASSRLS mới đọc hoặc xóa chéo tenant được. BYPASSRLS gói trong một role riêng thay vì trao cho
-- mep_app hay mep_owner, vì hai role đó chạy toàn bộ code của ứng dụng và Flyway:
--   - NOLOGIN: không ai đăng nhập bằng role này, nó chỉ làm chủ hàm (hàm SECURITY DEFINER chạy với quyền của chủ);
--   - NOINHERIT và chỉ mep_owner được SET ROLE sang nó (WITH INHERIT FALSE, SET TRUE): Flyway chạy migration thường vẫn chịu
--     RLS, chỉ khi migration tự viết "set role mep_cross_tenant" mới tạo hoặc thay được hàm đa tenant; mep_app và
--     mep_readonly không có đường nào vào role này, chỉ được EXECUTE từng hàm mà migration cấp rõ cho mep_app.
-- DatabaseRoleGuard từ chối khởi động nếu role kết nối của ứng dụng là thành viên của role bỏ qua RLS này.
--
-- Môi trường thật: DBA tạo role này bằng tay với đúng các thuộc tính dưới đây (dịch vụ database managed có thể đòi quyền đặc
-- biệt để cấp BYPASSRLS), rồi cấp thành viên cho role chạy Flyway như dòng GRANT ở cuối phần tạo role.

do $$
begin
    if not exists (select from pg_roles where rolname = 'mep_cross_tenant') then
        create role mep_cross_tenant nologin nosuperuser nocreatedb nocreaterole bypassrls noinherit;
    end if;
end
$$;

-- Chạy lại thì ép về đúng thuộc tính, phòng role đã tồn tại với thuộc tính khác (ví dụ ai đó cho đăng nhập).
alter role mep_cross_tenant nologin nosuperuser nocreatedb nocreaterole bypassrls noinherit;

-- Chạy lại không lỗi: PostgreSQL chỉ báo NOTICE khi thành viên đã có cùng tùy chọn.
grant mep_cross_tenant to mep_owner with inherit false, set true;

-- Mặc định PostgreSQL cho PUBLIC (mọi role) CONNECT và TEMPORARY trên database mới tạo. Thu cả hai:
--   - CONNECT: role nào tạo thêm (keycloak, role báo cáo thử nghiệm…) không tự kết nối được database nghiệp vụ; ba role
--     mep_* đã có CONNECT riêng ở 01-roles.sql (mep_owner còn CREATE);
--   - TEMPORARY: không role ứng dụng nào tạo được schema tạm pg_temp để chiếm tên đối tượng của hàm SECURITY DEFINER
--     (hàm còn tự đặt search_path = pg_catalog, pg_temp, đây là lớp phòng thủ thứ hai).
-- mep_owner (Flyway) giữ TEMPORARY riêng: migration dữ liệu có thể cần bảng tạm trung gian, và role này đã là role tin cậy nhất.
do $$
begin
    execute format('revoke connect, temporary on database %I from public', current_database());
    execute format('grant temporary on database %I to mep_owner', current_database());
end
$$;
