-- Nhân viên tối thiểu (GĐ 3 lát 0, ADR 0054): đủ để phiếu báo công đoạn ghi đúng người làm. GĐ 4 thêm cột vào chính bảng này;
-- không có lương, hợp đồng hay giấy tờ cá nhân ở đây.

create table hr.employee (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    code          varchar(50)   not null,
    full_name     varchar(200)  not null,
    org_unit_id   uuid          not null,            -- id của md.org_unit
    status        text          not null check (status in ('ACTIVE', 'INACTIVE')),
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint employee_tenant_id_uq unique (tenant_id, id)
);

create unique index employee_code_uq on hr.employee (tenant_id, lower(code));
create index employee_org_unit_idx on hr.employee (tenant_id, org_unit_id);

alter table hr.employee enable row level security;
alter table hr.employee force row level security;
create policy employee_tenant_isolation on hr.employee
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on hr.employee from mep_app;

comment on table hr.employee is 'Nhân viên (ADR 0054): mã, tên, đơn vị, trạng thái; không xóa, nghỉ việc là INACTIVE. GĐ 4 thêm cột';
