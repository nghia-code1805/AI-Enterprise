-- Định mức sản xuất (GĐ 3 lát 0, thiết kế GĐ 3 mục 4): trung tâm công việc, BOM, routing, thông số hoạch định, giá kế hoạch.
-- Không phải chứng từ: không duyệt, có @AuditTrail. Phiên bản BOM, routing đã đưa vào dùng thì service không cho sửa.

create table mfg.work_center (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    code          varchar(50)   not null,
    name          varchar(200)  not null,
    org_unit_id   uuid          not null,            -- id của md.org_unit loại WORKSHOP; không đổi sau khi tạo
    status        text          not null check (status in ('ACTIVE', 'INACTIVE')),
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint work_center_tenant_id_uq unique (tenant_id, id)
);

create unique index work_center_code_uq on mfg.work_center (tenant_id, lower(code));

alter table mfg.work_center enable row level security;
alter table mfg.work_center force row level security;
create policy work_center_tenant_isolation on mfg.work_center
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on mfg.work_center from mep_app;

comment on table mfg.work_center is 'Trung tâm công việc hoặc máy của một phân xưởng; công đoạn chạy ở đây';

-- ---------------------------------------------------------------- mfg.bom

create table mfg.bom (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    item_id       uuid          not null,            -- id của md.item: bán thành phẩm hoặc sản phẩm
    version_no    integer       not null check (version_no > 0),
    effective_from date         not null,
    status        text          not null check (status in ('DRAFT', 'ACTIVE', 'INACTIVE')),
    output_quantity numeric(19,4) not null check (output_quantity > 0), -- số sản phẩm (đơn vị cơ sở) mà bộ dòng làm ra
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint bom_tenant_id_uq unique (tenant_id, id),
    constraint bom_version_uq unique (tenant_id, item_id, version_no)
);

-- Bản hiệu lực ở một ngày là bản ACTIVE có effective_from lớn nhất không sau ngày đó, nên hai bản ACTIVE không trùng ngày.
create unique index bom_active_date_uq on mfg.bom (tenant_id, item_id, effective_from) where status = 'ACTIVE';

alter table mfg.bom enable row level security;
alter table mfg.bom force row level security;
create policy bom_tenant_isolation on mfg.bom
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table mfg.bom is 'Phiên bản định mức vật tư của một mặt hàng: DRAFT sửa được, ACTIVE đã khóa nội dung, INACTIVE đã ngừng dùng';

create table mfg.bom_line (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    bom_id        uuid          not null,
    line_no       integer       not null check (line_no > 0),
    kind          text          not null check (kind in ('MATERIAL', 'SCRAP')),
    item_id       uuid          not null,            -- id của md.item
    uom_id        uuid          not null,            -- id của md.uom
    quantity      numeric(19,4) not null check (quantity > 0),
    base_quantity numeric(19,4) not null check (base_quantity > 0), -- theo đơn vị cơ sở
    scrap_percent numeric(7,4)  not null check (scrap_percent between 0 and 100), -- hao hụt cộng thêm vào nhu cầu
    estimated_unit_value numeric(19,4),              -- VND cho một đơn vị cơ sở phế liệu, chỉ dòng SCRAP
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint bom_line_tenant_id_uq unique (tenant_id, id),
    constraint bom_line_bom_fk foreign key (tenant_id, bom_id) references mfg.bom (tenant_id, id),
    constraint bom_line_scrap_ck check (
        (kind = 'MATERIAL' and estimated_unit_value is null)
        or (kind = 'SCRAP' and estimated_unit_value > 0 and scrap_percent = 0))
);

create unique index bom_line_no_uq on mfg.bom_line (tenant_id, bom_id, line_no);
create index bom_line_item_idx on mfg.bom_line (tenant_id, item_id);

alter table mfg.bom_line enable row level security;
alter table mfg.bom_line force row level security;
create policy bom_line_tenant_isolation on mfg.bom_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table mfg.bom_line is 'Dòng định mức: vật tư cần (MATERIAL) hoặc phế liệu thu hồi dự kiến (SCRAP)';

-- ---------------------------------------------------------------- mfg.routing

create table mfg.routing (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    item_id       uuid          not null,            -- id của md.item: bán thành phẩm hoặc sản phẩm
    version_no    integer       not null check (version_no > 0),
    effective_from date         not null,
    status        text          not null check (status in ('DRAFT', 'ACTIVE', 'INACTIVE')),
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint routing_tenant_id_uq unique (tenant_id, id),
    constraint routing_version_uq unique (tenant_id, item_id, version_no)
);

-- Bản hiệu lực ở một ngày là bản ACTIVE có effective_from lớn nhất không sau ngày đó, nên hai bản ACTIVE không trùng ngày.
create unique index routing_active_date_uq on mfg.routing (tenant_id, item_id, effective_from) where status = 'ACTIVE';

alter table mfg.routing enable row level security;
alter table mfg.routing force row level security;
create policy routing_tenant_isolation on mfg.routing
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table mfg.routing is 'Phiên bản quy trình công đoạn của một mặt hàng: DRAFT sửa được, ACTIVE đã khóa nội dung, INACTIVE đã ngừng dùng';

create table mfg.routing_op (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    routing_id    uuid          not null,
    op_no         integer       not null check (op_no > 0), -- thứ tự công đoạn, từ 1
    name          varchar(200)  not null,
    work_center_id uuid         not null,
    machine_hours numeric(19,4) not null check (machine_hours >= 0), -- giờ máy chuẩn cho một sản phẩm
    labor_hours   numeric(19,4) not null check (labor_hours >= 0),   -- giờ công chuẩn cho một sản phẩm
    piece_rate    numeric(19,4) not null check (piece_rate >= 0),    -- VND khoán cho một sản phẩm đạt
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint routing_op_tenant_id_uq unique (tenant_id, id),
    constraint routing_op_routing_fk foreign key (tenant_id, routing_id) references mfg.routing (tenant_id, id),
    constraint routing_op_work_center_fk foreign key (tenant_id, work_center_id) references mfg.work_center (tenant_id, id)
);

create unique index routing_op_no_uq on mfg.routing_op (tenant_id, routing_id, op_no);
create index routing_op_work_center_idx on mfg.routing_op (tenant_id, work_center_id);

alter table mfg.routing_op enable row level security;
alter table mfg.routing_op force row level security;
create policy routing_op_tenant_isolation on mfg.routing_op
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table mfg.routing_op is 'Công đoạn của một phiên bản quy trình: nơi làm, giờ chuẩn và đơn giá khoán cho một sản phẩm';

-- ---------------------------------------------------------------- mfg.item_planning

create table mfg.item_planning (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    item_id       uuid          not null,            -- id của md.item, một dòng mỗi mặt hàng
    procurement   text          not null check (procurement in ('MAKE', 'BUY')),
    lead_time_days integer      not null check (lead_time_days between 0 and 1000),
    safety_stock  numeric(19,4) not null check (safety_stock >= 0),
    lot_multiple  numeric(19,4) check (lot_multiple > 0), -- trống là không làm tròn lô
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint item_planning_tenant_id_uq unique (tenant_id, id),
    constraint item_planning_item_uq unique (tenant_id, item_id)
);

alter table mfg.item_planning enable row level security;
alter table mfg.item_planning force row level security;
create policy item_planning_tenant_isolation on mfg.item_planning
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on mfg.item_planning from mep_app;

comment on table mfg.item_planning is 'Thông số hoạch định của mặt hàng cho MRP (ADR 0053); số lượng theo đơn vị cơ sở';

-- ---------------------------------------------------------------- mfg.planned_cost

create table mfg.planned_cost (
    id            uuid          primary key,
    seq           bigint        generated always as identity, -- thứ tự ghi: cùng ngày thì dòng ghi sau thay dòng trước
    tenant_id     uuid          not null,
    item_id       uuid          not null,            -- id của md.item: bán thành phẩm hoặc sản phẩm
    effective_from date         not null,
    unit_cost     numeric(19,4) not null check (unit_cost > 0), -- VND cho một đơn vị cơ sở
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint planned_cost_tenant_id_uq unique (tenant_id, id),
    constraint planned_cost_seq_uq unique (seq)
);

create index planned_cost_lookup_idx on mfg.planned_cost (tenant_id, item_id, effective_from desc, seq desc);

alter table mfg.planned_cost enable row level security;
alter table mfg.planned_cost force row level security;
create policy planned_cost_tenant_isolation on mfg.planned_cost
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on mfg.planned_cost from mep_app;
create trigger planned_cost_append_only before update or delete on mfg.planned_cost
    for each row execute function plt.append_only();
create trigger planned_cost_forbid_truncate before truncate on mfg.planned_cost
    for each statement execute function plt.append_only();

comment on table mfg.planned_cost is 'Giá kế hoạch dùng làm giá tạm khi nhập kho sản phẩm (Q-7), chỉ thêm: nhập sai thì thêm dòng mới';
