-- Tạo role và database riêng của integration-gateway (mục 9.1, ADR 0049): việc đã nhận từ lõi và nhật ký gửi/nhận. Tách khỏi database
-- nghiệp vụ `mep`: gateway không đọc, không ghi dữ liệu của lõi, và role `mep_*` của lõi không vào được database này.
-- Chạy bằng superuser của image postgres (docker-entrypoint-initdb.d) hoặc của Testcontainers; chạy lại không lỗi. Volume dev tạo trước
-- GĐ 2 lát 4 không cần làm mới, chỉ chạy tay script này (CLAUDE.md, mục Lệnh).
--   mep_gateway : role gateway dùng để kết nối, là chủ database `mep_gateway` (Flyway của gateway dùng chung).
-- Mật khẩu trùng tên role CHỈ dành cho máy dev và test; môi trường thật tạo role với mật khẩu từ kho bí mật (MEP_GATEWAY_DB_PASSWORD).

do $$
begin
    if not exists (select from pg_roles where rolname = 'mep_gateway') then
        create role mep_gateway login password 'mep_gateway' nosuperuser nocreatedb nocreaterole nobypassrls;
    end if;
end
$$;

-- `create database` không chạy được trong khối `do`: để psql chạy câu lệnh sinh ra bằng \gexec, chỉ khi database chưa có.
select 'create database mep_gateway owner mep_gateway'
where not exists (select from pg_database where datname = 'mep_gateway')
\gexec

revoke connect, temporary on database mep_gateway from public;
