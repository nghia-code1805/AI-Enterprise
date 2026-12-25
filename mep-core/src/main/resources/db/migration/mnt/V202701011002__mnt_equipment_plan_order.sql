-- Thiết bị, chỉ số giờ máy, kế hoạch và phiếu bảo trì (GĐ 5 lát 4a, ADR 0063, thiết kế lát 4 mục 2–5) — module maintenance, schema mnt.
-- Không bảng nào mang tiền ở lát này; phiếu bảo trì không phải chứng từ.

create table mnt.equipment (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    code                 varchar(50)   not null check (code <> ''),
    name                 varchar(200)  not null check (name <> ''),
    org_unit_id          uuid          not null,             -- đơn vị giữ thiết bị (md.org_unit)
    work_center_id       uuid,                               -- trung tâm công việc (mfg.work_center), không bắt buộc
    fixed_asset_id       uuid,                               -- thẻ tài sản cố định (acc.fixed_asset), không bắt buộc
    serial_no            varchar(100),
    in_service_on        date,
    status               text          not null check (status in ('ACTIVE', 'INACTIVE')),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint equipment_tenant_id_uq unique (tenant_id, id)
);
create unique index equipment_code_uq on mnt.equipment (tenant_id, lower(code));
create index equipment_org_unit_idx on mnt.equipment (tenant_id, org_unit_id);
create index equipment_work_center_idx on mnt.equipment (tenant_id, work_center_id);
alter table mnt.equipment enable row level security;
alter table mnt.equipment force row level security;
create policy equipment_tenant_isolation on mnt.equipment
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mnt.equipment from mep_app;
comment on table mnt.equipment is 'Thiết bị; mã không đổi, không xóa, ngừng dùng bằng trạng thái';

create table mnt.maintenance_plan (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    code                 varchar(50)   not null check (code <> ''),
    name                 varchar(200)  not null check (name <> ''),
    equipment_id         uuid          not null,
    work_content         varchar(2000) not null check (work_content <> ''),
    interval_days        integer       check (interval_days between 1 and 3650),
    interval_hours       numeric(19,4) check (interval_hours > 0),
    hour_source          text          check (hour_source in ('METER', 'WORK_CENTER')),
    lead_days            integer       not null check (lead_days between 0 and 60),
    estimated_hours      numeric(19,4) check (estimated_hours >= 0),
    cycle_start_on       date          not null,             -- mốc tính kỳ: ngày làm xong, hoặc ngày bỏ qua kỳ
    cycle_start_hours    numeric(19,4),                      -- giờ cộng dồn của đồng hồ tại mốc, chỉ nguồn METER
    last_done_on         date,                               -- lần làm gần nhất
    next_due_on          date,                               -- ngày tới hạn theo số ngày; sửa tay được
    status               text          not null check (status in ('ACTIVE', 'INACTIVE')),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint maintenance_plan_tenant_id_uq unique (tenant_id, id),
    constraint maintenance_plan_equipment_fk foreign key (tenant_id, equipment_id) references mnt.equipment (tenant_id, id),
    constraint maintenance_plan_interval_ck check (interval_days is not null or interval_hours is not null),
    constraint maintenance_plan_due_ck check ((interval_days is null) = (next_due_on is null) and next_due_on >= cycle_start_on),
    constraint maintenance_plan_hours_ck check ((interval_hours is null) = (hour_source is null)
        and (cycle_start_hours is not null) = (hour_source is not distinct from 'METER'))
);
create unique index maintenance_plan_code_uq on mnt.maintenance_plan (tenant_id, lower(code));
create index maintenance_plan_equipment_idx on mnt.maintenance_plan (tenant_id, equipment_id);
alter table mnt.maintenance_plan enable row level security;
alter table mnt.maintenance_plan force row level security;
create policy maintenance_plan_tenant_isolation on mnt.maintenance_plan
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mnt.maintenance_plan from mep_app;
comment on table mnt.maintenance_plan is 'Kế hoạch bảo trì định kỳ theo số ngày, số giờ máy, hoặc cả hai (cái nào tới trước)';

create table mnt.maintenance_order (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    code                 varchar(30)   not null check (code ~ '^PBT-[0-9]{4}-[0-9]{6,}$'),
    kind                 text          not null check (kind in ('PERIODIC', 'REPAIR')),
    equipment_id         uuid          not null,
    maintenance_plan_id  uuid,
    due_on               date,
    due_reason           text          check (due_reason in ('DATE', 'HOURS', 'EARLY')),
    planned_on           date,
    estimated_hours      numeric(19,4) check (estimated_hours >= 0),
    description          varchar(2000) not null check (description <> ''),
    status               text          not null check (status in ('OPEN', 'DONE', 'CANCELLED')),
    done_on              date,
    work_done            varchar(2000),
    labor_hours          numeric(19,4) check (labor_hours >= 0),
    cancel_reason        varchar(500),
    closed_at            timestamptz,
    closed_by            uuid,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint maintenance_order_tenant_id_uq unique (tenant_id, id),
    constraint maintenance_order_equipment_fk foreign key (tenant_id, equipment_id) references mnt.equipment (tenant_id, id),
    constraint maintenance_order_plan_fk foreign key (tenant_id, maintenance_plan_id) references mnt.maintenance_plan (tenant_id, id),
    constraint maintenance_order_kind_ck check ((kind = 'PERIODIC') = (maintenance_plan_id is not null)
        and (maintenance_plan_id is null) = (due_on is null) and (due_on is null) = (due_reason is null)),
    constraint maintenance_order_closed_ck check ((status = 'OPEN') = (closed_at is null) and (closed_at is null) = (closed_by is null)
        and (status = 'DONE') = (done_on is not null) and (status = 'DONE') = (work_done is not null)
        and (status = 'CANCELLED') = (cancel_reason is not null))
);
create unique index maintenance_order_code_uq on mnt.maintenance_order (tenant_id, code);
-- Đúng một phiếu cho mỗi kỳ (TK-52): kế hoạch còn phiếu mở thì không có phiếu thứ hai, dù việc theo lịch chạy lại hay chạy hai nơi.
create unique index maintenance_order_open_plan_uq on mnt.maintenance_order (tenant_id, maintenance_plan_id) where status = 'OPEN';
create index maintenance_order_plan_idx on mnt.maintenance_order (tenant_id, maintenance_plan_id);
create index maintenance_order_equipment_idx on mnt.maintenance_order (tenant_id, equipment_id);
create index maintenance_order_status_idx on mnt.maintenance_order (tenant_id, status, due_on);
alter table mnt.maintenance_order enable row level security;
alter table mnt.maintenance_order force row level security;
create policy maintenance_order_tenant_isolation on mnt.maintenance_order
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mnt.maintenance_order from mep_app;
comment on table mnt.maintenance_order is 'Phiếu bảo trì: phiếu làm việc, không duyệt, không phải chứng từ (ADR 0063)';

create table mnt.meter_reading (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    seq                  bigint        generated always as identity,
    equipment_id         uuid          not null,
    read_on              date          not null,
    reading              numeric(19,4) not null check (reading >= 0),
    replaced_final       numeric(19,4) check (replaced_final >= 0), -- có giá trị là dòng thay đồng hồ: chỉ số cuối của đồng hồ cũ
    total_hours          numeric(19,4) not null check (total_hours >= 0), -- giờ cộng dồn từ dòng đầu, không đổi khi thay đồng hồ
    maintenance_order_id uuid,                               -- nhập lúc hoàn thành phiếu này
    voided_at            timestamptz,
    voided_by            uuid,
    void_reason          varchar(500),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint meter_reading_equipment_fk foreign key (tenant_id, equipment_id) references mnt.equipment (tenant_id, id),
    constraint meter_reading_order_fk foreign key (tenant_id, maintenance_order_id) references mnt.maintenance_order (tenant_id, id),
    constraint meter_reading_void_ck check ((voided_at is null) = (voided_by is null) and (voided_at is null) = (void_reason is null))
);
create index meter_reading_equipment_idx on mnt.meter_reading (tenant_id, equipment_id, read_on, seq);
create index meter_reading_order_idx on mnt.meter_reading (tenant_id, maintenance_order_id);
alter table mnt.meter_reading enable row level security;
alter table mnt.meter_reading force row level security;
create policy meter_reading_tenant_isolation on mnt.meter_reading
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
-- Chỉ thêm; dòng gõ sai thì đánh dấu loại kèm lý do.
revoke update, delete, truncate on mnt.meter_reading from mep_app;
grant update (voided_at, voided_by, void_reason, version, updated_at, updated_by) on mnt.meter_reading to mep_app;
comment on table mnt.meter_reading is 'Chỉ số đồng hồ giờ máy của thiết bị, chỉ thêm';
