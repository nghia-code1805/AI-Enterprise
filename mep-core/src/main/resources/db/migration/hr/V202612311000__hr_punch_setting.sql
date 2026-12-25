-- Bốn số để suy ra công từ lượt quẹt thẻ (GĐ 5 lát 3b, ADR 0062, thiết kế lát 3 mục 4.4) — module hr, schema hr.

create table hr.punch_setting (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    grace_minutes        integer       not null check (grace_minutes between 0 and 60),
    rounding_minutes     integer       not null check (rounding_minutes in (1, 5, 10, 15, 30)),
    overtime_min_minutes integer       not null check (overtime_min_minutes between 0 and 240),
    duplicate_minutes    integer       not null check (duplicate_minutes between 0 and 60),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null
);
create unique index punch_setting_tenant_uq on hr.punch_setting (tenant_id);
alter table hr.punch_setting enable row level security;
alter table hr.punch_setting force row level security;
create policy punch_setting_tenant_isolation on hr.punch_setting
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table hr.punch_setting is 'Cách suy ra công từ lượt quẹt, một dòng mỗi tenant; chưa có dòng thì không bỏ qua phút nào, bước 1 phút, ở lại từ 30 phút, quẹt lặp dưới 5 phút';
