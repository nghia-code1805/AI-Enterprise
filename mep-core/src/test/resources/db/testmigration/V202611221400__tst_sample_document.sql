-- Chỉ dùng cho test (nạp qua MepTestDatabaseConfiguration, không có trong JAR chạy thật): schema tst và bảng mẫu
-- tst.sample_document để kiểm hạ tầng dùng chung (cách ly tenant bằng RLS, khóa lạc quan, nhật ký tạo/sửa) trước khi
-- có bảng nghiệp vụ thật ở GĐ 0.
create schema tst;
comment on schema tst is 'Chỉ dùng cho test: bảng mẫu kiểm hạ tầng dùng chung, không thuộc module nghiệp vụ nào';

-- Cấp quyền giống mọi schema module (ADR 0011): mep_app có DML, mep_readonly chỉ đọc, trên bảng và sequence mep_owner tạo sau này.
grant usage on schema tst to mep_app, mep_readonly;
alter default privileges for role mep_owner in schema tst grant select, insert, update, delete on tables to mep_app;
alter default privileges for role mep_owner in schema tst grant select on tables to mep_readonly;
alter default privileges for role mep_owner in schema tst grant usage, select on sequences to mep_app;
alter default privileges for role mep_owner in schema tst grant select on sequences to mep_readonly;

create table tst.sample_document (
    id uuid primary key,
    tenant_id uuid not null,
    code varchar(30) not null,
    amount numeric(19,0) not null,
    status text not null check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    version bigint not null,
    created_at timestamptz not null,
    created_by uuid not null,
    updated_at timestamptz not null,
    updated_by uuid not null
);

comment on table tst.sample_document is 'Chứng từ mẫu của test: mô phỏng một bảng nghiệp vụ có tenant_id, vòng đời trạng thái, khóa lạc quan và nhật ký tạo/sửa';

create index sample_document_tenant_idx on tst.sample_document (tenant_id);

-- Row-Level Security (ADR 0004): FORCE để chủ bảng cũng chịu policy; biến phiên trống hoặc chưa đặt thì không thấy dòng nào.
alter table tst.sample_document enable row level security;
alter table tst.sample_document force row level security;
create policy sample_document_tenant_isolation on tst.sample_document
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
