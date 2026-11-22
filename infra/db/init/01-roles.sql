-- Tạo ba role của MEP khi PostgreSQL khởi tạo database lần đầu (ADR 0011).
-- Chạy bằng superuser của image postgres (docker-entrypoint-initdb.d) hoặc của Testcontainers; chạy lại không lỗi.
--   mep_owner    : Flyway dùng để chạy migration, là chủ mọi schema và bảng; không dùng lúc ứng dụng chạy.
--   mep_app      : ứng dụng kết nối bằng role này; chỉ có DML, không tạo hay sửa cấu trúc; chịu Row-Level Security.
--   mep_readonly : báo cáo, chỉ đọc.
-- Cả ba NOSUPERUSER NOBYPASSRLS để Row-Level Security (ADR 0004) luôn có hiệu lực.
-- Mật khẩu trùng tên role CHỈ dành cho máy dev và test; môi trường thật tạo role với mật khẩu riêng.

do $$
begin
    if not exists (select from pg_roles where rolname = 'mep_owner') then
        create role mep_owner login password 'mep_owner' nosuperuser nocreatedb nocreaterole nobypassrls;
    end if;
end
$$;

do $$
begin
    if not exists (select from pg_roles where rolname = 'mep_app') then
        create role mep_app login password 'mep_app' nosuperuser nocreatedb nocreaterole nobypassrls;
    end if;
end
$$;

do $$
begin
    if not exists (select from pg_roles where rolname = 'mep_readonly') then
        create role mep_readonly login password 'mep_readonly' nosuperuser nocreatedb nocreaterole nobypassrls;
    end if;
end
$$;

-- Quyền trên database hiện tại (mep ở docker-compose, test ở Testcontainers).
-- mep_owner cần create để Flyway tạo được các schema của module.
do $$
begin
    execute format('grant connect, create on database %I to mep_owner', current_database());
    execute format('grant connect on database %I to mep_app, mep_readonly', current_database());
end
$$;
