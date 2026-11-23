-- Tạo role và database cho Keycloak (ADR 0013). Keycloak lưu người dùng, mật khẩu băm và phiên đăng nhập ở đây,
-- tách hẳn khỏi database nghiệp vụ `mep`: lõi và Flyway không đụng tới, role `mep_*` không có quyền trên database này.
-- Chạy bằng superuser của image postgres (docker-entrypoint-initdb.d) hoặc của Testcontainers, sau 01-roles.sql; chạy lại không lỗi.
--   keycloak : role Keycloak dùng để kết nối (KC_DB_USERNAME) và là chủ database `keycloak`.
-- NOSUPERUSER NOBYPASSRLS như ba role của MEP. Mật khẩu trùng tên role CHỈ dành cho máy dev và test.
-- Script này cũng chạy trong mọi PostgreSQL của Testcontainers (MepPostgres chép cả thư mục): database `keycloak` ở đó không dùng.

do $$
begin
    if not exists (select from pg_roles where rolname = 'keycloak') then
        create role keycloak login password 'keycloak' nosuperuser nocreatedb nocreaterole nobypassrls;
    end if;
end
$$;

-- `create database` không chạy được trong khối `do` (không được nằm trong transaction): để psql chạy câu lệnh
-- sinh ra bằng \gexec, và chỉ sinh khi database chưa có.
select 'create database keycloak owner keycloak'
where not exists (select from pg_database where datname = 'keycloak')
\gexec
