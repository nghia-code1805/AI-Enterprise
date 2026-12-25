-- GĐ 4 lát 6 (thiết kế mục 10): số lũy kế của năm trước khi dùng MEP, cho tổng hợp thuế năm và giới hạn làm thêm giờ cả năm.

create table hr.tax_opening (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    employee_id          uuid          not null,
    tax_year             integer       not null check (tax_year between 2000 and 2999),
    taxable_income       numeric(19,0) not null check (taxable_income >= 0),      -- thu nhập chịu thuế đã trả trong năm
    employee_insurance   numeric(19,0) not null check (employee_insurance >= 0),  -- bảo hiểm người lao động đóng, được trừ
    tax_withheld         numeric(19,0) not null check (tax_withheld >= 0),
    dependent_months     integer       not null check (dependent_months >= 0),    -- tổng số tháng của mọi người phụ thuộc
    overtime_hours       numeric(19,4) not null check (overtime_hours >= 0),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint tax_opening_withheld_ck check (tax_withheld <= taxable_income),
    constraint tax_opening_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create unique index tax_opening_uq on hr.tax_opening (tenant_id, employee_id, tax_year);
alter table hr.tax_opening enable row level security;
alter table hr.tax_opening force row level security;
create policy tax_opening_tenant_isolation on hr.tax_opening
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.tax_opening from mep_readonly;
revoke delete on hr.tax_opening from mep_app;
comment on table hr.tax_opening is 'Thu nhập, bảo hiểm, thuế và giờ làm thêm lũy kế của một người trong năm chuyển đổi; mỗi lần nhập thay cả dòng';
