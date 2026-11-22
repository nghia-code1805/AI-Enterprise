-- Cấp quyền cho mep_app (DML) và mep_readonly (chỉ đọc) trên mọi bảng và sequence mep_owner tạo ở schema sal (ADR 0011).
grant usage on schema sal to mep_app, mep_readonly;
alter default privileges for role mep_owner in schema sal grant select, insert, update, delete on tables to mep_app;
alter default privileges for role mep_owner in schema sal grant select on tables to mep_readonly;
alter default privileges for role mep_owner in schema sal grant usage, select on sequences to mep_app;
alter default privileges for role mep_owner in schema sal grant select on sequences to mep_readonly;
