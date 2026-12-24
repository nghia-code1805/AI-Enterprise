-- Hồ sơ nhân viên (GĐ 4 lát 0, thiết kế GĐ 4 mục 3, ADR 0056). Dữ liệu cá nhân và tài khoản nằm ngoài hr.employee vì cần quyền đọc riêng;
-- role báo cáo mep_readonly không đọc các bảng này.

alter table hr.employee add column hire_date  date;            -- ngày vào làm
alter table hr.employee add column leave_date date;            -- ngày làm việc cuối; hợp đồng không tính sau ngày này
alter table hr.employee add column cost_group text;            -- nhóm chi phí tiền lương
alter table hr.employee add constraint employee_cost_group_ck
    check (cost_group in ('DIRECT_LABOR', 'WORKSHOP', 'SALES', 'ADMIN'));
alter table hr.employee add constraint employee_dates_ck check (leave_date is null or hire_date is null or leave_date >= hire_date);

comment on column hr.employee.cost_group is 'DIRECT_LABOR (622) | WORKSHOP (6271) | SALES (6411) | ADMIN (6421); trống thì chưa tính lương được';
comment on column hr.employee.leave_date is 'Ngày làm việc cuối cùng; hợp đồng không tính lương sau ngày này';

create table hr.employee_private (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    employee_id          uuid          not null,
    birth_date           date,
    id_no                varchar(30),                       -- số căn cước, hộ chiếu
    id_issued_on         date,
    id_issued_at         varchar(200),
    tax_code             varchar(20),                       -- mã số thuế cá nhân
    social_insurance_no  varchar(20),
    address              varchar(500),
    phone                varchar(30),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint employee_private_tenant_id_uq unique (tenant_id, id),
    constraint employee_private_employee_uq unique (tenant_id, employee_id),
    constraint employee_private_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);

alter table hr.employee_private enable row level security;
alter table hr.employee_private force row level security;
create policy employee_private_tenant_isolation on hr.employee_private
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on hr.employee_private from mep_app;
revoke select on hr.employee_private from mep_readonly;

comment on table hr.employee_private is 'Dữ liệu cá nhân của nhân viên, một - một; nhật ký thay đổi không ghi giá trị (ADR 0056)';

create table hr.employee_bank_account (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    employee_id          uuid          not null,
    bank_name            varchar(200)  not null,
    account_no           varchar(50)   not null,
    account_holder       varchar(200)  not null,
    status               text          not null check (status in ('ACTIVE', 'INACTIVE')),
    details_changed_at   timestamptz   not null,            -- lần cuối đổi ngân hàng, số hoặc chủ tài khoản
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint employee_bank_account_tenant_id_uq unique (tenant_id, id),
    constraint employee_bank_account_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);

create unique index employee_bank_account_active_uq on hr.employee_bank_account (tenant_id, employee_id) where status = 'ACTIVE';
create index employee_bank_account_employee_idx on hr.employee_bank_account (tenant_id, employee_id);

alter table hr.employee_bank_account enable row level security;
alter table hr.employee_bank_account force row level security;
create policy employee_bank_account_tenant_isolation on hr.employee_bank_account
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on hr.employee_bank_account from mep_app;
revoke select on hr.employee_bank_account from mep_readonly;

comment on table hr.employee_bank_account is 'Tài khoản nhận lương; mỗi nhân viên tối đa một tài khoản đang dùng, không xóa (ADR 0056)';

create table hr.dependent (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    employee_id          uuid          not null,
    full_name            varchar(200)  not null,
    relationship         text          not null check (relationship in ('CHILD', 'SPOUSE', 'PARENT', 'OTHER')),
    tax_code             varchar(20),
    id_no                varchar(30),
    from_month           date          not null check (from_month = date_trunc('month', from_month)::date),
    to_month             date          check (to_month = date_trunc('month', to_month)::date),  -- tháng cuối còn giảm trừ; trống: chưa hết
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint dependent_identity_ck check (tax_code is not null or id_no is not null),
    constraint dependent_period_ck check (to_month is null or to_month >= from_month),
    constraint dependent_tenant_id_uq unique (tenant_id, id),
    constraint dependent_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);

create index dependent_employee_idx on hr.dependent (tenant_id, employee_id);
create index dependent_tax_code_idx on hr.dependent (tenant_id, lower(tax_code)) where tax_code is not null;
create index dependent_id_no_idx on hr.dependent (tenant_id, lower(id_no)) where id_no is not null;

alter table hr.dependent enable row level security;
alter table hr.dependent force row level security;
create policy dependent_tenant_isolation on hr.dependent
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke select on hr.dependent from mep_readonly;

comment on table hr.dependent is 'Người phụ thuộc theo tháng giảm trừ; một người không được tính hai lần trong cùng tháng (service kiểm dưới khóa theo tenant)';
