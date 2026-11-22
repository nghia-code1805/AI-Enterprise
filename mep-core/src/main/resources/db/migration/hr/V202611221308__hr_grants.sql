-- Cấp quyền cho mep_app (DML) và mep_readonly (chỉ đọc) trên mọi bảng và sequence mep_owner tạo ở schema hr (ADR 0011).
grant usage on schema hr to mep_app, mep_readonly;
alter default privileges for role mep_owner in schema hr grant select, insert, update, delete on tables to mep_app;
alter default privileges for role mep_owner in schema hr grant select on tables to mep_readonly;
alter default privileges for role mep_owner in schema hr grant usage, select on sequences to mep_app;
alter default privileges for role mep_owner in schema hr grant select on sequences to mep_readonly;
