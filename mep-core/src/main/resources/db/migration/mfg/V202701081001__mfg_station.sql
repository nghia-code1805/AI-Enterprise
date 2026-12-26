-- Trạm xưởng (GĐ 5 lát 7a, ADR 0066, thiết kế lát 7 mục 3–6).

create table mfg.station (
    id             uuid          primary key,
    tenant_id      uuid          not null,
    code           varchar(50)   not null check (code <> ''),
    name           varchar(200)  not null check (name <> ''),
    work_center_id uuid          not null,
    user_id        uuid          not null,                -- tài khoản đăng nhập của trạm (plt.app_user)
    status         varchar(20)   not null check (status in ('ACTIVE', 'INACTIVE')),
    version        bigint        not null,
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    updated_at     timestamptz   not null,
    updated_by     uuid          not null,
    constraint station_tenant_id_uq unique (tenant_id, id),
    constraint station_center_fk foreign key (tenant_id, work_center_id) references mfg.work_center (tenant_id, id)
);
create unique index station_code_uq on mfg.station (tenant_id, lower(code));
create unique index station_user_uq on mfg.station (tenant_id, user_id) where status = 'ACTIVE';
create index station_center_idx on mfg.station (tenant_id, work_center_id);
alter table mfg.station enable row level security;
alter table mfg.station force row level security;
create policy station_tenant_isolation on mfg.station
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mfg.station from mep_app;
comment on table mfg.station is 'Trạm xưởng: một trung tâm công việc, một tài khoản; mã không đổi, không xóa';

create table mfg.station_session (
    id                  uuid          primary key,         -- do trạm sinh; không phải bí mật, chỉ dùng được cùng token của chính trạm
    tenant_id           uuid          not null,
    station_id          uuid          not null,
    employee_id         uuid          not null,            -- hr.employee
    pin_change_required boolean       not null,            -- chưa đổi PIN được cấp thì chỉ đổi PIN được
    opened_at           timestamptz   not null,
    last_used_at        timestamptz   not null,
    closed_at           timestamptz,
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint station_session_station_fk foreign key (tenant_id, station_id) references mfg.station (tenant_id, id)
);
create unique index station_session_open_uq on mfg.station_session (tenant_id, station_id) where closed_at is null;
create index station_session_station_idx on mfg.station_session (tenant_id, station_id, opened_at);
alter table mfg.station_session enable row level security;
alter table mfg.station_session force row level security;
create policy station_session_tenant_isolation on mfg.station_session
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table mfg.station_session is 'Phiên của công nhân ở trạm; mỗi trạm một phiên đang mở, ba phút không bấm thì hết';

create table mfg.station_entry (
    id                            uuid          primary key,
    tenant_id                     uuid          not null,
    station_id                    uuid          not null,
    work_center_id                uuid          not null, -- trung tâm của công đoạn lúc bấm
    employee_id                   uuid          not null, -- hr.employee
    production_order_operation_id uuid          not null,
    equipment_id                  uuid,                   -- mnt.equipment; trống khi trung tâm chưa khai máy
    equipment_code                varchar(50),            -- mã máy lúc bấm
    started_at                    timestamptz   not null, -- giờ máy chủ, bỏ phần giây
    finished_at                   timestamptz,
    work_date                     date          not null, -- ngày bắt đầu ca
    shift_id                      uuid          not null, -- hr.shift
    shift_code                    varchar(20)   not null check (shift_code <> ''), -- mã ca lúc bấm
    good_quantity                 numeric(19,4) not null check (good_quantity >= 0),
    rejected_quantity             numeric(19,4) not null check (rejected_quantity >= 0),
    version                       bigint        not null,
    created_at                    timestamptz   not null,
    created_by                    uuid          not null,
    updated_at                    timestamptz   not null,
    updated_by                    uuid          not null,
    constraint station_entry_times_ck check (finished_at >= started_at),
    constraint station_entry_open_ck check (finished_at is not null or good_quantity + rejected_quantity = 0),
    constraint station_entry_machine_ck check ((equipment_id is null) = (equipment_code is null)),
    constraint station_entry_station_fk foreign key (tenant_id, station_id) references mfg.station (tenant_id, id),
    constraint station_entry_center_fk foreign key (tenant_id, work_center_id) references mfg.work_center (tenant_id, id),
    constraint station_entry_operation_fk foreign key (tenant_id, production_order_operation_id)
        references mfg.production_order_operation (tenant_id, id)
);
create unique index station_entry_working_uq on mfg.station_entry (tenant_id, employee_id) where finished_at is null;
create index station_entry_center_idx on mfg.station_entry (tenant_id, work_center_id, work_date);
create index station_entry_station_idx on mfg.station_entry (tenant_id, station_id, started_at);
create index station_entry_operation_idx on mfg.station_entry (tenant_id, production_order_operation_id);
alter table mfg.station_entry enable row level security;
alter table mfg.station_entry force row level security;
create policy station_entry_tenant_isolation on mfg.station_entry
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mfg.station_entry from mep_app;
comment on table mfg.station_entry is 'Dòng việc công nhân bấm ở trạm: dữ liệu gốc để quản đốc gom thành phiếu báo công đoạn nháp; tiền khoán và giá thành không đọc bảng này';
