-- Năng lực trung tâm công việc và giờ kế hoạch đã chốt (GĐ 5 lát 6a, ADR 0065, thiết kế lát 6 mục 3).

create table mfg.work_center_capacity (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    work_center_id     uuid          not null,
    machine_count      integer       not null check (machine_count between 1 and 200), -- số chỗ làm: số máy, hoặc số bàn khi làm tay
    efficiency_percent numeric(9,4)  not null check (efficiency_percent > 0 and efficiency_percent <= 200),
    shift_ids          uuid[]        not null check (cardinality(shift_ids) between 1 and 6), -- ca thường ngày (hr.shift)
    since              date          not null,        -- ngày khai lần đầu: giờ kế hoạch chốt từ ngày này
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint work_center_capacity_center_fk foreign key (tenant_id, work_center_id) references mfg.work_center (tenant_id, id)
);
create unique index work_center_capacity_center_uq on mfg.work_center_capacity (tenant_id, work_center_id);
alter table mfg.work_center_capacity enable row level security;
alter table mfg.work_center_capacity force row level security;
create policy work_center_capacity_tenant_isolation on mfg.work_center_capacity
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mfg.work_center_capacity from mep_app;
comment on table mfg.work_center_capacity is 'Năng lực của trung tâm công việc, một dòng mỗi trung tâm; đổi thì có tác dụng từ hôm nay, giờ kế hoạch đã chốt không đổi';

create table mfg.work_center_day (
    id             uuid          primary key,
    tenant_id      uuid          not null,
    work_center_id uuid          not null,
    work_date      date          not null,
    shift_ids      uuid[]        not null check (cardinality(shift_ids) <= 6), -- thay cả lịch chung của ngày; rỗng là nghỉ
    note           varchar(500),
    version        bigint        not null,
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    updated_at     timestamptz   not null,
    updated_by     uuid          not null,
    constraint work_center_day_center_fk foreign key (tenant_id, work_center_id) references mfg.work_center (tenant_id, id)
);
create unique index work_center_day_uq on mfg.work_center_day (tenant_id, work_center_id, work_date);
alter table mfg.work_center_day enable row level security;
alter table mfg.work_center_day force row level security;
create policy work_center_day_tenant_isolation on mfg.work_center_day
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table mfg.work_center_day is 'Ngày riêng của trung tâm công việc: làm bù Chủ nhật, tăng ca, tắt máy; không có dòng thì theo ca thường ngày và lịch nghỉ chung';

create table mfg.capacity_day (
    id             uuid          primary key,
    tenant_id      uuid          not null,
    work_center_id uuid          not null,
    work_date      date          not null,
    planned_hours  numeric(19,4) not null check (planned_hours >= 0), -- số chỗ làm nhân giờ ca đã trừ nghỉ; ngày nghỉ là 0
    version        bigint        not null,
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    updated_at     timestamptz   not null,
    updated_by     uuid          not null,
    constraint capacity_day_center_fk foreign key (tenant_id, work_center_id) references mfg.work_center (tenant_id, id)
);
create unique index capacity_day_uq on mfg.capacity_day (tenant_id, work_center_id, work_date);
create index capacity_day_date_idx on mfg.capacity_day (tenant_id, work_date);
alter table mfg.capacity_day enable row level security;
alter table mfg.capacity_day force row level security;
create policy capacity_day_tenant_isolation on mfg.capacity_day
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mfg.capacity_day from mep_app;
comment on table mfg.capacity_day is 'Giờ kế hoạch đã chốt của từng ngày đã qua (TK-83), mẫu số của OEE; chỉ tính lại khi sửa ngày riêng của đúng ngày đó';
