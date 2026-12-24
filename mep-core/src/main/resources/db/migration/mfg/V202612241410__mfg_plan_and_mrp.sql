-- Kế hoạch sản xuất và MRP (GĐ 3 lát 4, ADR 0053, thiết kế GĐ 3 mục 7) — module manufacturing, schema mfg.
-- mfg.demand_forecast, mfg.plan_line: người lập kế hoạch nhập và sửa thẳng, xóa được (không phải chứng từ).
-- mfg.mrp_run, mfg.mrp_issue, mfg.mrp_suggestion: một lần chạy MRP, vấn đề và đề xuất của nó; core-worker tính.
-- mfg.production_order: thêm dòng đơn bán tham chiếu của lệnh làm theo đơn.

create table mfg.demand_forecast (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    item_id              uuid          not null,           -- id của md.item
    month                date          not null check (extract(day from month) = 1), -- ngày đầu tháng
    quantity             numeric(19,4) not null check (quantity > 0), -- đơn vị cơ sở
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint demand_forecast_tenant_id_uq unique (tenant_id, id),
    constraint demand_forecast_item_month_uq unique (tenant_id, item_id, month)
);

create index demand_forecast_month_idx on mfg.demand_forecast (tenant_id, month);

alter table mfg.demand_forecast enable row level security;
alter table mfg.demand_forecast force row level security;
create policy demand_forecast_tenant_isolation on mfg.demand_forecast
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table mfg.demand_forecast is 'Dự báo nhu cầu theo mặt hàng và tháng (H-1), chỉ dùng để gợi ý kế hoạch; MRP không đọc bảng này';

create table mfg.plan_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    item_id              uuid          not null,           -- id của md.item
    due_date             date          not null,           -- ngày cần có hàng
    quantity             numeric(19,4) not null check (quantity > 0), -- đơn vị cơ sở
    note                 varchar(500),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint plan_line_tenant_id_uq unique (tenant_id, id)
);

create index plan_line_due_idx on mfg.plan_line (tenant_id, due_date);

alter table mfg.plan_line enable row level security;
alter table mfg.plan_line force row level security;
create policy plan_line_tenant_isolation on mfg.plan_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table mfg.plan_line is 'Kế hoạch sản xuất tổng (MPS): cần bao nhiêu mặt hàng vào ngày nào; người lập kế hoạch giữ, là nhu cầu độc lập duy nhất của MRP (ADR 0053)';

create table mfg.mrp_run (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    from_date            date          not null,           -- ngày yêu cầu chạy: tồn và hàng đang về tính từ ngày này
    to_date              date          not null,
    status               text          not null check (status in ('REQUESTED', 'DONE', 'FAILED')),
    finished_at          timestamptz,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint mrp_run_dates_ck check (to_date >= from_date),
    constraint mrp_run_finished_ck check ((status = 'REQUESTED') = (finished_at is null)),
    constraint mrp_run_tenant_id_uq unique (tenant_id, id)
);

-- Mỗi doanh nghiệp một lần chạy đang mở.
create unique index mrp_run_open_uq on mfg.mrp_run (tenant_id) where status = 'REQUESTED';
create index mrp_run_created_idx on mfg.mrp_run (tenant_id, created_at);

alter table mfg.mrp_run enable row level security;
alter table mfg.mrp_run force row level security;
create policy mrp_run_tenant_isolation on mfg.mrp_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on mfg.mrp_run from mep_app;

comment on table mfg.mrp_run is 'Một lần chạy MRP theo yêu cầu (ADR 0053): core-api ghi REQUESTED kèm sự kiện mfg.MrpRequested, core-worker tính rồi đặt DONE; FAILED là lần chạy quá lâu không xong, bị lần sau thay';

create table mfg.mrp_issue (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    mrp_run_id           uuid          not null,
    line_no              integer       not null check (line_no > 0),
    item_id              uuid          not null,           -- id của md.item
    message              varchar(500)  not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint mrp_issue_line_uq unique (tenant_id, mrp_run_id, line_no),
    constraint mrp_issue_run_fk foreign key (tenant_id, mrp_run_id) references mfg.mrp_run (tenant_id, id)
);

alter table mfg.mrp_issue enable row level security;
alter table mfg.mrp_issue force row level security;
create policy mrp_issue_tenant_isolation on mfg.mrp_issue
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on mfg.mrp_issue from mep_app;

comment on table mfg.mrp_issue is 'Vấn đề nghiệp vụ của một lần chạy MRP (mặt hàng tự làm chưa có BOM hiệu lực…): ghi lại chứ không làm hỏng lần chạy';

create table mfg.mrp_suggestion (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    mrp_run_id           uuid          not null,
    kind                 text          not null check (kind in ('BUY', 'MAKE')),
    item_id              uuid          not null,           -- id của md.item
    quantity             numeric(19,4) not null check (quantity > 0), -- đơn vị cơ sở, đã làm tròn theo bội số lô
    start_date           date          not null,           -- ngày cần trừ thời gian chờ; có thể đã qua
    need_date            date          not null,
    late                 boolean       not null,           -- ngày bắt đầu đã qua lúc chạy
    plan_demand          numeric(19,4) not null check (plan_demand >= 0),      -- nhu cầu ngày cần: từ kế hoạch
    order_demand         numeric(19,4) not null check (order_demand >= 0),     -- từ lệnh sản xuất chưa đóng
    dependent_demand     numeric(19,4) not null check (dependent_demand >= 0), -- từ lệnh dự kiến của cấp trên
    status               text          not null check (status in ('OPEN', 'CONVERTED')),
    document_type        varchar(50),
    document_id          uuid,                             -- đề nghị mua hoặc lệnh sản xuất nháp đã sinh
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint mrp_suggestion_dates_ck check (start_date <= need_date),
    constraint mrp_suggestion_document_ck check (
        (status = 'CONVERTED') = (document_id is not null) and (document_id is null) = (document_type is null)),
    constraint mrp_suggestion_tenant_id_uq unique (tenant_id, id),
    constraint mrp_suggestion_run_fk foreign key (tenant_id, mrp_run_id) references mfg.mrp_run (tenant_id, id)
);

create index mrp_suggestion_status_idx on mfg.mrp_suggestion (tenant_id, status, need_date);
create index mrp_suggestion_run_idx on mfg.mrp_suggestion (tenant_id, mrp_run_id);

alter table mfg.mrp_suggestion enable row level security;
alter table mfg.mrp_suggestion force row level security;
create policy mrp_suggestion_tenant_isolation on mfg.mrp_suggestion
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table mfg.mrp_suggestion is 'Đề xuất mua hoặc làm của MRP, không phải chứng từ: lần chạy sau thay mọi đề xuất còn OPEN; chuyển đổi thành đề nghị mua hoặc lệnh sản xuất nháp (H-4)';

alter table mfg.production_order add column sales_order_line_id uuid; -- id của sal.sales_order_line, chỉ để tham chiếu

comment on column mfg.production_order.sales_order_line_id is 'Dòng đơn bán mà lệnh làm theo (MTO), chỉ để tham chiếu';
