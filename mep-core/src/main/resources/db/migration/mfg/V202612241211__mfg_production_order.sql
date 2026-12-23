-- Lệnh sản xuất (GĐ 3 lát 1, ADR 0051, thiết kế GĐ 3 mục 5) — module manufacturing, schema mfg.
-- mfg.production_setting: mức cho phép nhập vượt số lượng lệnh và xuất vượt định mức của tenant.
-- mfg.production_order/_material/_operation: lệnh theo khung chứng từ, định mức và công đoạn chép từ BOM, routing lúc lập.
-- mfg.order_stock_line: mỗi dòng phiếu kho của lệnh đã ghi sổ một dòng, chỉ thêm.

create table mfg.production_setting (
    id                      uuid         primary key,
    tenant_id               uuid         not null,
    over_production_percent numeric(9,4) not null check (over_production_percent between 0 and 100),
    over_issue_percent      numeric(9,4) not null check (over_issue_percent between 0 and 100),
    version                 bigint       not null,
    created_at              timestamptz  not null,
    created_by              uuid         not null,
    updated_at              timestamptz  not null,
    updated_by              uuid         not null
);

create unique index production_setting_tenant_uq on mfg.production_setting (tenant_id);

alter table mfg.production_setting enable row level security;
alter table mfg.production_setting force row level security;
create policy production_setting_tenant_isolation on mfg.production_setting
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on mfg.production_setting from mep_app;

comment on table mfg.production_setting is 'Cài đặt sản xuất của tenant, một dòng (thiếu dòng là 0%): mức nhập vượt số lượng lệnh, mức xuất vượt định mức trước khi phải duyệt riêng';

-- ---------------------------------------------------------------- mfg.production_order

create table mfg.production_order (
    id                    uuid          primary key,
    tenant_id             uuid          not null,
    org_unit_id           uuid          not null,    -- phân xưởng thực hiện (md.org_unit loại WORKSHOP)
    doc_date              date          not null,
    doc_no                varchar(30),               -- LSX-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status                text          not null default 'DRAFT'
                          check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id        uuid,                      -- không dùng: lệnh kết thúc bằng close
    retention_class       varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until       date,
    content_hash          char(64),
    item_id               uuid          not null,    -- id của md.item: bán thành phẩm hoặc sản phẩm
    quantity              numeric(19,4) not null check (quantity > 0), -- số lượng cần làm, đơn vị cơ sở
    bom_id                uuid          not null,    -- phiên bản BOM đã chép định mức
    routing_id            uuid,                      -- phiên bản quy trình đã chép công đoạn; trống khi mặt hàng chưa có
    material_warehouse_id uuid          not null,    -- id của md.warehouse: xuất, trả nguyên vật liệu và nhập phế liệu
    receipt_warehouse_id  uuid          not null,    -- id của md.warehouse: nhập sản phẩm
    start_date            date          not null,    -- ngày bắt đầu: BOM và quy trình hiệu lực tính ở ngày này
    due_date              date          not null,
    description           text          not null,
    received_quantity     numeric(19,4) not null check (received_quantity >= 0), -- đã nhập kho, đơn vị cơ sở
    rejected_quantity     numeric(19,4) not null check (rejected_quantity >= 0), -- không đạt lúc nhập kho, đơn vị cơ sở
    closed_on             date,                      -- ngày đóng lệnh
    closed_by             uuid,
    close_reason          text,
    version               bigint        not null,
    created_at            timestamptz   not null,
    created_by            uuid          not null,
    updated_at            timestamptz   not null,
    updated_by            uuid          not null,
    constraint production_order_no_reversal_ck check (reversal_of_id is null),
    constraint production_order_dates_ck check (due_date >= start_date),
    constraint production_order_closed_ck check ((closed_on is null) = (closed_by is null)),
    constraint production_order_tenant_id_uq unique (tenant_id, id)
);

create unique index production_order_doc_no_uq on mfg.production_order (tenant_id, doc_no) where doc_no is not null;
create index production_order_date_idx on mfg.production_order (tenant_id, doc_date);
create index production_order_item_idx on mfg.production_order (tenant_id, item_id);
create index production_order_open_idx on mfg.production_order (tenant_id, org_unit_id) where status = 'APPROVED' and closed_on is null;

alter table mfg.production_order enable row level security;
alter table mfg.production_order force row level security;
create policy production_order_tenant_isolation on mfg.production_order
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger production_order_forbid_delete before delete on mfg.production_order
    for each row execute function plt.forbid_delete_unless_draft();
create trigger production_order_forbid_change_when_posted before update on mfg.production_order
    for each row execute function plt.forbid_change_when_posted();
create trigger production_order_forbid_status_regression before update on mfg.production_order
    for each row execute function plt.forbid_status_regression();

comment on table mfg.production_order is 'Lệnh sản xuất PRODUCTION_ORDER (LSX): duyệt là phát hành và giữ nguyên vật liệu, dừng ở APPROVED, kết thúc bằng close; là nguồn của bốn loại phiếu kho (ADR 0051)';

create table mfg.production_order_material (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    production_order_id  uuid          not null,
    line_no              integer       not null check (line_no > 0),
    kind                 text          not null check (kind in ('MATERIAL', 'SCRAP')),
    item_id              uuid          not null,     -- id của md.item
    required_quantity    numeric(19,4) not null check (required_quantity > 0), -- định mức cho cả lệnh, đơn vị cơ sở, gồm hao hụt
    estimated_unit_value numeric(19,4) check (estimated_unit_value > 0),       -- giá ước tính của phế liệu cho một đơn vị cơ sở
    issued_quantity      numeric(19,4) not null check (issued_quantity >= 0),  -- đã xuất cho lệnh, đơn vị cơ sở
    issued_amount        numeric(19,0) not null check (issued_amount >= 0),
    returned_quantity    numeric(19,4) not null check (returned_quantity >= 0), -- đã trả kho; dòng SCRAP: phế liệu đã thu hồi
    returned_amount      numeric(19,0) not null check (returned_amount >= 0),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint production_order_material_scrap_ck check ((kind = 'SCRAP') = (estimated_unit_value is not null)),
    constraint production_order_material_net_ck check (
        case when kind = 'MATERIAL' then returned_quantity <= issued_quantity and returned_amount <= issued_amount
            else issued_quantity = 0 and issued_amount = 0 end),
    constraint production_order_material_tenant_id_uq unique (tenant_id, id),
    constraint production_order_material_order_id_uq unique (tenant_id, production_order_id, id),
    constraint production_order_material_order_fk foreign key (tenant_id, production_order_id)
        references mfg.production_order (tenant_id, id)
);

create unique index production_order_material_no_uq on mfg.production_order_material (tenant_id, production_order_id, line_no);
create index production_order_material_item_idx on mfg.production_order_material (tenant_id, item_id);

alter table mfg.production_order_material enable row level security;
alter table mfg.production_order_material force row level security;
create policy production_order_material_tenant_isolation on mfg.production_order_material
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger production_order_material_forbid_change_when_header_posted
    before insert or update or delete on mfg.production_order_material
    for each row execute function plt.forbid_line_change_when_header_posted('mfg.production_order', 'production_order_id');

comment on table mfg.production_order_material is 'Định mức của lệnh, chép từ BOM lúc lập (sửa được khi còn nháp, TK-2): vật tư và phế liệu dự kiến; số đã xuất, đã trả ghi khi phiếu kho ghi sổ';

create table mfg.production_order_operation (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    production_order_id uuid          not null,
    op_no               integer       not null check (op_no > 0),
    name                varchar(200)  not null,
    work_center_id      uuid          not null,
    machine_hours       numeric(19,4) not null check (machine_hours >= 0), -- giờ máy chuẩn cho một sản phẩm
    labor_hours         numeric(19,4) not null check (labor_hours >= 0),   -- giờ công chuẩn cho một sản phẩm
    piece_rate          numeric(19,4) not null check (piece_rate >= 0),    -- đơn giá khoán (VND) cho một sản phẩm
    good_quantity       numeric(19,4) not null check (good_quantity >= 0),     -- số đạt đã báo (lát 2)
    rejected_quantity   numeric(19,4) not null check (rejected_quantity >= 0), -- số hỏng đã báo (lát 2)
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint production_order_operation_tenant_id_uq unique (tenant_id, id),
    constraint production_order_operation_order_id_uq unique (tenant_id, production_order_id, id),
    constraint production_order_operation_order_fk foreign key (tenant_id, production_order_id)
        references mfg.production_order (tenant_id, id),
    constraint production_order_operation_center_fk foreign key (tenant_id, work_center_id)
        references mfg.work_center (tenant_id, id)
);

create unique index production_order_operation_no_uq on mfg.production_order_operation (tenant_id, production_order_id, op_no);
create index production_order_operation_center_idx on mfg.production_order_operation (tenant_id, work_center_id);

alter table mfg.production_order_operation enable row level security;
alter table mfg.production_order_operation force row level security;
create policy production_order_operation_tenant_isolation on mfg.production_order_operation
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger production_order_operation_forbid_change_when_header_posted
    before insert or update or delete on mfg.production_order_operation
    for each row execute function plt.forbid_line_change_when_header_posted('mfg.production_order', 'production_order_id');

comment on table mfg.production_order_operation is 'Công đoạn của lệnh, chép từ quy trình lúc lập: giờ chuẩn, đơn giá khoán; số đạt và số hỏng ghi khi duyệt phiếu báo công đoạn';

-- ---------------------------------------------------------------- mfg.order_stock_line

create table mfg.order_stock_line (
    id                     uuid          primary key,
    tenant_id              uuid          not null,
    production_order_id    uuid          not null,   -- id của mfg.production_order
    production_order_material_id uuid,               -- dòng định mức; trống với phiếu nhập sản phẩm
    move_type              text          not null
                           check (move_type in ('PRODUCTION_ISSUE', 'MATERIAL_RETURN', 'PRODUCTION_RECEIPT', 'PRODUCTION_SCRAP')),
    stock_move_id          uuid          not null,   -- id của inv.stock_move
    stock_move_line_id     uuid          not null,   -- id của inv.stock_move_line
    item_id                uuid          not null,   -- id của md.item
    moved_on               date          not null,   -- ngày phiếu kho
    base_quantity          numeric(19,4) not null check (base_quantity > 0),
    rejected_base_quantity numeric(19,4) not null check (rejected_base_quantity >= 0), -- không đạt, chỉ phiếu nhập sản phẩm
    amount                 numeric(19,0) not null check (amount >= 0), -- giá trị (VND) của dòng phiếu kho
    reversed_on            date,                     -- ngày phiếu đảo; trống là còn hiệu lực
    created_at             timestamptz   not null,
    created_by             uuid          not null,
    constraint order_stock_line_material_ck check (
        (move_type = 'PRODUCTION_RECEIPT') = (production_order_material_id is null)),
    constraint order_stock_line_tenant_id_uq unique (tenant_id, id),
    -- Khóa ngoại ghép giữ lệnh và dòng định mức khớp nhau. Không trỏ thẳng sang mfg.production_order: dòng này sinh ra sau khi lệnh đã
    -- duyệt, không phải dòng của lệnh, nên không gắn trigger bảo vệ dòng (như sal.delivery_line).
    constraint order_stock_line_material_fk foreign key (tenant_id, production_order_id, production_order_material_id)
        references mfg.production_order_material (tenant_id, production_order_id, id)
);

create unique index order_stock_line_move_line_uq on mfg.order_stock_line (tenant_id, stock_move_line_id);
create index order_stock_line_order_idx on mfg.order_stock_line (tenant_id, production_order_id, production_order_material_id);
create index order_stock_line_move_idx on mfg.order_stock_line (tenant_id, stock_move_id);
create index order_stock_line_date_idx on mfg.order_stock_line (tenant_id, moved_on);

alter table mfg.order_stock_line enable row level security;
alter table mfg.order_stock_line force row level security;
create policy order_stock_line_tenant_isolation on mfg.order_stock_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete, truncate on mfg.order_stock_line from mep_app;
grant update (reversed_on) on mfg.order_stock_line to mep_app;

comment on table mfg.order_stock_line is 'Dòng phiếu kho đã ghi sổ của lệnh sản xuất (xuất, trả nguyên vật liệu, nhập sản phẩm, nhập phế liệu): số lượng, giá trị; chỉ cột reversed_on đổi được (ngày phiếu kho bị đảo, để số theo tháng trừ ở đúng tháng đảo)';
