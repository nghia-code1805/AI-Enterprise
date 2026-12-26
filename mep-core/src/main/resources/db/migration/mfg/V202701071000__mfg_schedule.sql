-- Lịch xưởng (GĐ 5 lát 6b, ADR 0065, thiết kế lát 6 mục 4–6).
-- mfg.schedule_priority, mfg.schedule_pin: ý của người lập lịch. mfg.schedule_run và bốn bảng kết quả: core-worker xếp, mỗi lần chạy xong
-- thay kết quả của lần trước.

create table mfg.schedule_priority (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    production_order_id uuid         not null,
    priority           integer       not null check (priority between 1 and 999), -- số nhỏ xếp trước
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint schedule_priority_order_fk foreign key (tenant_id, production_order_id) references mfg.production_order (tenant_id, id)
);
create unique index schedule_priority_order_uq on mfg.schedule_priority (tenant_id, production_order_id);
alter table mfg.schedule_priority enable row level security;
alter table mfg.schedule_priority force row level security;
create policy schedule_priority_tenant_isolation on mfg.schedule_priority
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table mfg.schedule_priority is 'Thứ tự ưu tiên của lệnh khi xếp lịch (LX-4); lệnh có số xếp trước mọi lệnh không có. Có tác dụng từ lần xếp sau';

create table mfg.schedule_pin (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    production_order_operation_id uuid not null,
    start_at           timestamptz   not null,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint schedule_pin_operation_fk foreign key (tenant_id, production_order_operation_id)
        references mfg.production_order_operation (tenant_id, id)
);
create unique index schedule_pin_operation_uq on mfg.schedule_pin (tenant_id, production_order_operation_id);
alter table mfg.schedule_pin enable row level security;
alter table mfg.schedule_pin force row level security;
create policy schedule_pin_tenant_isolation on mfg.schedule_pin
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table mfg.schedule_pin is 'Giờ bắt đầu ghim cho công đoạn (LX-4); máy bận hoặc ngoài giờ làm thì lần xếp lịch dời đi và báo vấn đề';

create table mfg.schedule_run (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    base_at            timestamptz   not null, -- giờ gốc, tròn phút: lúc yêu cầu
    until_date         date          not null,
    status             text          not null check (status in ('REQUESTED', 'DONE', 'FAILED')),
    finished_at        timestamptz,
    order_count        integer       not null check (order_count >= 0),
    late_count         integer       not null check (late_count >= 0),
    unscheduled_count  integer       not null check (unscheduled_count >= 0), -- lệnh còn công đoạn không có giờ
    bottleneck_work_center_id uuid,            -- mfg.work_center mà các lệnh trễ chờ nhiều nhất
    bottleneck_wait_minutes   bigint check (bottleneck_wait_minutes > 0),
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint schedule_run_finished_ck check ((status = 'REQUESTED') = (finished_at is null)),
    constraint schedule_run_bottleneck_ck check ((bottleneck_work_center_id is null) = (bottleneck_wait_minutes is null)),
    constraint schedule_run_tenant_id_uq unique (tenant_id, id)
);
-- Mỗi doanh nghiệp một lần chạy đang mở.
create unique index schedule_run_open_uq on mfg.schedule_run (tenant_id) where status = 'REQUESTED';
create index schedule_run_created_idx on mfg.schedule_run (tenant_id, created_at);
alter table mfg.schedule_run enable row level security;
alter table mfg.schedule_run force row level security;
create policy schedule_run_tenant_isolation on mfg.schedule_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mfg.schedule_run from mep_app;
comment on table mfg.schedule_run is 'Một lần xếp lịch theo yêu cầu (ADR 0065): core-api ghi REQUESTED kèm sự kiện mfg.ScheduleRequested, core-worker xếp rồi đặt DONE; FAILED là lần quá lâu không xong, bị lần sau thay. Dòng tổng hợp được giữ, kết quả chi tiết thì không';

create table mfg.schedule_operation (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    schedule_run_id    uuid          not null,
    production_order_id uuid         not null, -- id của mfg.production_order, chép từ công đoạn
    production_order_operation_id uuid not null,
    work_center_id     uuid          not null,
    lane_no            integer       check (lane_no > 0), -- chỗ làm; trống khi công đoạn không có giờ chuẩn
    equipment_id       uuid,                   -- id của mnt.equipment
    equipment_code     varchar(50),            -- mã máy lúc xếp
    quantity           numeric(19,4) not null check (quantity > 0), -- số còn phải làm lúc xếp
    start_at           timestamptz   not null,
    end_at             timestamptz   not null,
    wait_minutes       bigint        not null check (wait_minutes >= 0), -- giờ mở cửa từ lúc làm được tới lúc bắt đầu
    pinned             boolean       not null,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint schedule_operation_times_ck check (end_at >= start_at),
    constraint schedule_operation_run_fk foreign key (tenant_id, schedule_run_id) references mfg.schedule_run (tenant_id, id),
    constraint schedule_operation_operation_fk foreign key (tenant_id, production_order_operation_id)
        references mfg.production_order_operation (tenant_id, id),
    constraint schedule_operation_center_fk foreign key (tenant_id, work_center_id) references mfg.work_center (tenant_id, id)
);
create unique index schedule_operation_uq on mfg.schedule_operation (tenant_id, production_order_operation_id);
create index schedule_operation_run_idx on mfg.schedule_operation (tenant_id, schedule_run_id);
create index schedule_operation_center_idx on mfg.schedule_operation (tenant_id, work_center_id, start_at);
alter table mfg.schedule_operation enable row level security;
alter table mfg.schedule_operation force row level security;
create policy schedule_operation_tenant_isolation on mfg.schedule_operation
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke update on mfg.schedule_operation from mep_app;
comment on table mfg.schedule_operation is 'Lịch từng công đoạn của lần xếp xong gần nhất; không phải chứng từ, không chặn ai báo công đoạn khác với lịch';

create table mfg.schedule_order (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    schedule_run_id    uuid          not null,
    production_order_id uuid         not null,
    finish_at          timestamptz,            -- trống khi còn công đoạn chưa xếp được
    due_date           date          not null, -- hạn của lệnh lúc xếp
    late               boolean       not null,
    late_days          integer       check (late_days >= 0),
    wait_minutes       bigint        not null check (wait_minutes >= 0),
    longest_wait_center_id uuid,               -- mfg.work_center mà lệnh chờ lâu nhất; trống khi không chờ
    shortage_quantity  numeric(19,4) not null check (shortage_quantity >= 0), -- số sẽ thiếu vì có hàng hỏng
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint schedule_order_finish_ck check ((finish_at is null) = (late_days is null)),
    constraint schedule_order_run_fk foreign key (tenant_id, schedule_run_id) references mfg.schedule_run (tenant_id, id),
    constraint schedule_order_order_fk foreign key (tenant_id, production_order_id) references mfg.production_order (tenant_id, id)
);
create unique index schedule_order_uq on mfg.schedule_order (tenant_id, production_order_id);
create index schedule_order_run_idx on mfg.schedule_order (tenant_id, schedule_run_id);
alter table mfg.schedule_order enable row level security;
alter table mfg.schedule_order force row level security;
create policy schedule_order_tenant_isolation on mfg.schedule_order
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke update on mfg.schedule_order from mep_app;
comment on table mfg.schedule_order is 'Lúc xong, số ngày trễ và giờ chờ của từng lệnh ở lần xếp xong gần nhất';

create table mfg.schedule_load (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    schedule_run_id    uuid          not null,
    work_center_id     uuid          not null,
    work_date          date          not null, -- ngày bắt đầu ca
    available_minutes  integer       not null check (available_minutes >= 0), -- mọi chỗ làm, từ giờ gốc, đã trừ bảo trì
    scheduled_minutes  integer       not null,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint schedule_load_minutes_ck check (scheduled_minutes between 0 and available_minutes),
    constraint schedule_load_run_fk foreign key (tenant_id, schedule_run_id) references mfg.schedule_run (tenant_id, id),
    constraint schedule_load_center_fk foreign key (tenant_id, work_center_id) references mfg.work_center (tenant_id, id)
);
create unique index schedule_load_uq on mfg.schedule_load (tenant_id, work_center_id, work_date);
create index schedule_load_run_idx on mfg.schedule_load (tenant_id, schedule_run_id);
alter table mfg.schedule_load enable row level security;
alter table mfg.schedule_load force row level security;
create policy schedule_load_tenant_isolation on mfg.schedule_load
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke update on mfg.schedule_load from mep_app;
comment on table mfg.schedule_load is 'Tải của từng trung tâm mỗi ngày ở lần xếp xong gần nhất';

create table mfg.schedule_issue (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    schedule_run_id    uuid          not null,
    line_no            integer       not null check (line_no > 0),
    kind               text          not null check (kind in ('NO_CAPACITY', 'SHIFT_INVALID', 'EXTRA_MACHINES', 'MAINTENANCE_NOT_PLANNED',
        'MACHINE_DOWN', 'NO_ROUTING', 'NO_STANDARD_TIME', 'BEYOND_HORIZON', 'PIN_MOVED', 'PIN_BEFORE_PREVIOUS', 'PIN_BEFORE_START',
        'SHORTAGE')),
    production_order_id uuid,                  -- id của mfg.production_order, chỉ để mở tới
    production_order_operation_id uuid,        -- id của mfg.production_order_operation, chỉ để mở tới
    work_center_id     uuid,                   -- id của mfg.work_center, chỉ để mở tới
    message            varchar(500)  not null,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint schedule_issue_run_fk foreign key (tenant_id, schedule_run_id) references mfg.schedule_run (tenant_id, id)
);
create unique index schedule_issue_uq on mfg.schedule_issue (tenant_id, schedule_run_id, line_no);
alter table mfg.schedule_issue enable row level security;
alter table mfg.schedule_issue force row level security;
create policy schedule_issue_tenant_isolation on mfg.schedule_issue
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke update on mfg.schedule_issue from mep_app;
comment on table mfg.schedule_issue is 'Vấn đề của lần xếp xong gần nhất: ghi lại chứ không làm hỏng lần chạy';
