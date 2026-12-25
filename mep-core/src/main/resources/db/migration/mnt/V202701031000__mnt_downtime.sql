-- Giờ dừng máy (GĐ 5 lát 4c, thiết kế lát 4 mục 7).
-- Hai lần dừng của một thiết bị không chồng giờ: service kiểm dưới MaintenanceLock; chỉ mục duy nhất giữ thêm phần "một lần đang dừng".

create table mnt.downtime (
    id             uuid          primary key,
    tenant_id      uuid          not null,
    equipment_id   uuid          not null,
    org_unit_id    uuid          not null,             -- đơn vị của thiết bị lúc ghi: máy chuyển chỗ thì số cũ vẫn thuộc nơi cũ
    work_center_id uuid,                               -- trung tâm công việc của thiết bị lúc ghi (mfg.work_center)
    started_at     timestamptz   not null,
    ended_at       timestamptz,                        -- trống là còn đang dừng
    lost_hours     numeric(19,4) check (lost_hours >= 0), -- giờ mất sản xuất, do người ghi nhập
    reason         varchar(20)   not null check (reason in ('BREAKDOWN', 'SETUP', 'NO_MATERIAL', 'NO_OPERATOR', 'OTHER', 'MAINTENANCE')),
    note           varchar(500),
    cancelled_at   timestamptz,
    cancelled_by   uuid,
    cancel_reason  varchar(500),
    version        bigint        not null,
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    updated_at     timestamptz   not null,
    updated_by     uuid          not null,
    constraint downtime_equipment_fk foreign key (tenant_id, equipment_id) references mnt.equipment (tenant_id, id),
    constraint downtime_ended_ck check (ended_at > started_at and (ended_at is null) = (lost_hours is null)),
    constraint downtime_lost_ck check (lost_hours * 3600 <= extract(epoch from ended_at - started_at)),
    constraint downtime_note_ck check (reason <> 'OTHER' or note is not null),
    constraint downtime_cancelled_ck check ((cancelled_at is null) = (cancelled_by is null)
        and (cancelled_at is null) = (cancel_reason is null))
);
create unique index downtime_ongoing_uq on mnt.downtime (tenant_id, equipment_id) where ended_at is null and cancelled_at is null;
create index downtime_equipment_idx on mnt.downtime (tenant_id, equipment_id, started_at);
create index downtime_started_idx on mnt.downtime (tenant_id, started_at);
alter table mnt.downtime enable row level security;
alter table mnt.downtime force row level security;
create policy downtime_tenant_isolation on mnt.downtime
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mnt.downtime from mep_app;
comment on table mnt.downtime is 'Lần dừng của thiết bị và giờ mất sản xuất; ghi sai thì sửa hoặc hủy kèm lý do';
