-- Schema mnt của module maintenance (Bảo trì thiết bị, GĐ 5 lát 4, ADR 0063).
-- Tự tạo schema: Flyway chỉ tạo các schema khai ở spring.flyway.schemas khi database còn trống, còn schema này thêm vào database đã có dữ liệu.
create schema if not exists mnt;
comment on schema mnt is 'MEP - Bảo trì thiết bị (GĐ 5)';

grant usage on schema mnt to mep_app, mep_readonly;
alter default privileges for role mep_owner in schema mnt grant select, insert, update, delete on tables to mep_app;
alter default privileges for role mep_owner in schema mnt grant select on tables to mep_readonly;
alter default privileges for role mep_owner in schema mnt grant usage, select on sequences to mep_app;
alter default privileges for role mep_owner in schema mnt grant select on sequences to mep_readonly;
