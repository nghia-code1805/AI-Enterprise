-- Cấp quyền cho mep_app (DML) và mep_readonly (chỉ đọc) trên mọi bảng và sequence mep_owner tạo ở schema bi (ADR 0011).
grant usage on schema bi to mep_app, mep_readonly;
alter default privileges for role mep_owner in schema bi grant select, insert, update, delete on tables to mep_app;
alter default privileges for role mep_owner in schema bi grant select on tables to mep_readonly;
alter default privileges for role mep_owner in schema bi grant usage, select on sequences to mep_app;
alter default privileges for role mep_owner in schema bi grant select on sequences to mep_readonly;
