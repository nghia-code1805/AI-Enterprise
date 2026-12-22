-- Kho lõi (GĐ 2 lát 1, ADR 0046, thiết kế GĐ 2 mục 4) — module inventory, schema inv.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- inv.costing_policy: phương pháp giá xuất kho của tenant (bình quân di động hoặc FIFO; thiếu dòng là bình quân di động).
-- inv.lot: lô và serial của mặt hàng theo dõi lô/serial.
-- inv.stock_move/stock_move_line: phiếu kho theo khung chứng từ; ba loại chứng từ (nhập PNK, xuất PXK, chuyển PCK) chung một
--   bảng, phân biệt bằng direction (single table). Duyệt đủ cấp là ghi sổ: tồn, giá trị và lớp giá đổi trong transaction duyệt.
-- inv.stock_balance: tồn theo mặt hàng × kho — dòng khóa của mọi biến động và giữ hàng; giá bình quân đọc từ đây.
-- inv.stock_location_balance: tồn theo mặt hàng × kho × vị trí × lô (vị trí, lô có thể trống).
-- inv.cost_layer: lớp giá FIFO theo mặt hàng × kho.
-- inv.reservation: giữ hàng của dòng chứng từ nguồn (đơn bán).
-- Tồn, lớp giá, giữ hàng không sửa qua API: chỉ đổi khi ghi sổ phiếu kho hoặc giữ, nhả hàng (InventoryApi). Không xóa dòng nào.

create table inv.costing_policy (
    id          uuid        primary key,
    tenant_id   uuid        not null,
    method      text        not null check (method in ('MOVING_AVERAGE', 'FIFO')),
    version     bigint      not null,
    created_at  timestamptz not null,
    created_by  uuid        not null,
    updated_at  timestamptz not null,
    updated_by  uuid        not null
);

create unique index costing_policy_tenant_uq on inv.costing_policy (tenant_id);

alter table inv.costing_policy enable row level security;
alter table inv.costing_policy force row level security;
create policy costing_policy_tenant_isolation on inv.costing_policy
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on inv.costing_policy from mep_app;

comment on table inv.costing_policy is 'Phương pháp giá xuất kho của tenant (ADR 0046): MOVING_AVERAGE hoặc FIFO, một dòng mỗi tenant, thiếu dòng là MOVING_AVERAGE; đổi bị chặn khi năm hiện tại đã có phiếu kho ghi sổ';

create table inv.lot (
    id              uuid         primary key,
    tenant_id       uuid         not null,
    item_id         uuid         not null,          -- id của md.item, không khóa ngoại
    kind            text         not null check (kind in ('LOT', 'SERIAL')),
    lot_no          varchar(100) not null,          -- số lô hoặc số serial; không phân biệt hoa thường trong một mặt hàng
    expiry_date     date,
    manufactured_on date,
    version         bigint       not null,
    created_at      timestamptz  not null,
    created_by      uuid         not null,
    updated_at      timestamptz  not null,
    updated_by      uuid         not null,
    constraint lot_tenant_id_uq unique (tenant_id, id)
);

create unique index lot_item_no_uq on inv.lot (tenant_id, item_id, lower(lot_no));

alter table inv.lot enable row level security;
alter table inv.lot force row level security;
create policy lot_tenant_isolation on inv.lot
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on inv.lot from mep_app;

comment on table inv.lot is 'Lô hoặc serial của mặt hàng (ADR 0046): serial là lô có tồn 0 hoặc 1; tạo khi lưu dòng phiếu nhập mang số lô mới; không xóa';

create table inv.stock_move (
    id               uuid         primary key,
    tenant_id        uuid         not null,
    org_unit_id      uuid         not null,          -- đơn vị của kho đi (kho của phiếu nhập, xuất)
    doc_date         date         not null,
    doc_no           varchar(30),                    -- PNK-, PXK-, PCK-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status           text         not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                           -- phiếu bị đảo, khi đây là phiếu đảo
    retention_class  varchar(4)   not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,
    content_hash     char(64),
    direction        text         not null check (direction in ('RECEIPT', 'ISSUE', 'TRANSFER')),
    move_type        text         not null
                     check (move_type in ('PURCHASE', 'SALES_RETURN', 'OPENING', 'PRODUCTION', 'SALES', 'OVERHEAD', 'TRANSFER')),
    warehouse_id     uuid         not null,          -- kho nhập, kho xuất, hoặc kho đi của phiếu chuyển; id của md.warehouse
    to_warehouse_id  uuid,                           -- kho đến, chỉ phiếu chuyển
    source_doc_type  varchar(30),                    -- loại chứng từ nguồn (PURCHASE_ORDER, SALES_ORDER…); cổng StockMoveSource
    source_doc_id    uuid,
    partner_type     text         check (partner_type in ('CUSTOMER', 'SUPPLIER')),
    partner_id       uuid,                           -- thông tin hiển thị, chép từ nguồn
    note             text,
    version          bigint       not null,
    created_at       timestamptz  not null,
    created_by       uuid         not null,
    updated_at       timestamptz  not null,
    updated_by       uuid         not null,
    constraint stock_move_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint stock_move_tenant_id_uq unique (tenant_id, id),
    constraint stock_move_reversal_fk foreign key (tenant_id, reversal_of_id) references inv.stock_move (tenant_id, id),
    constraint stock_move_type_ck check (
        (direction = 'RECEIPT' and move_type in ('PURCHASE', 'SALES_RETURN', 'OPENING', 'PRODUCTION'))
        or (direction = 'ISSUE' and move_type in ('SALES', 'OVERHEAD', 'PRODUCTION'))
        or (direction = 'TRANSFER' and move_type = 'TRANSFER')),
    constraint stock_move_to_warehouse_ck check (
        (direction = 'TRANSFER') = (to_warehouse_id is not null)
        and (to_warehouse_id is null or to_warehouse_id <> warehouse_id)),
    constraint stock_move_source_ck check ((source_doc_type is null) = (source_doc_id is null)),
    constraint stock_move_partner_ck check ((partner_type is null) = (partner_id is null))
);

create unique index stock_move_doc_no_uq on inv.stock_move (tenant_id, doc_no) where doc_no is not null;
create unique index stock_move_reversal_uq on inv.stock_move (tenant_id, reversal_of_id);
create index stock_move_date_idx on inv.stock_move (tenant_id, doc_date);
create index stock_move_warehouse_idx on inv.stock_move (tenant_id, warehouse_id);
create index stock_move_to_warehouse_idx on inv.stock_move (tenant_id, to_warehouse_id) where to_warehouse_id is not null;
create index stock_move_source_idx on inv.stock_move (tenant_id, source_doc_type, source_doc_id) where source_doc_id is not null;

alter table inv.stock_move enable row level security;
alter table inv.stock_move force row level security;
create policy stock_move_tenant_isolation on inv.stock_move
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Hàm trigger dùng chung của khung chứng từ (MEP01, MEP02, MEP04; mục 12.2, ADR 0044).
create trigger stock_move_forbid_delete before delete on inv.stock_move
    for each row execute function plt.forbid_delete_unless_draft();
create trigger stock_move_forbid_change_when_posted before update on inv.stock_move
    for each row execute function plt.forbid_change_when_posted();
create trigger stock_move_forbid_status_regression before update on inv.stock_move
    for each row execute function plt.forbid_status_regression();

comment on table inv.stock_move is 'Phiếu kho (ADR 0046): nhập STOCK_RECEIPT (PNK), xuất STOCK_ISSUE (PXK), chuyển STOCK_TRANSFER (PCK) chung một bảng theo direction; thủ kho xác nhận bằng duyệt, duyệt đủ cấp là ghi sổ tồn và giá trị';
comment on column inv.stock_move.direction is 'Loại chứng từ (cột phân biệt của single table): RECEIPT, ISSUE, TRANSFER; không đổi sau khi tạo';

create table inv.stock_move_line (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    stock_move_id    uuid          not null,
    line_no          integer       not null check (line_no > 0),
    item_id          uuid          not null,         -- id của md.item, không khóa ngoại
    uom_id           uuid          not null,         -- đơn vị tính nhập trên dòng
    quantity         numeric(19,4) not null check (quantity > 0),
    base_quantity    numeric(19,4) not null check (base_quantity > 0), -- quy đổi về đơn vị cơ sở lúc lưu dòng
    location_id      uuid,                           -- vị trí ở kho của phiếu (kho đi của phiếu chuyển)
    to_location_id   uuid,                           -- vị trí ở kho đến, chỉ phiếu chuyển
    lot_id           uuid,
    unit_cost        numeric(19,4),                  -- đơn giá theo đơn vị của dòng: dòng nhập lấy từ nguồn, dòng xuất do hệ thống điền
    amount           numeric(19,0) check (amount >= 0), -- giá trị dòng (VND): dòng nhập lúc lưu, dòng xuất lúc ghi sổ
    source_line_id   uuid,                           -- dòng của chứng từ nguồn
    original_line_id uuid,                           -- dòng của phiếu gốc, khi đây là dòng của phiếu đảo
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint stock_move_line_tenant_id_uq unique (tenant_id, id),
    constraint stock_move_line_move_fk foreign key (tenant_id, stock_move_id) references inv.stock_move (tenant_id, id),
    constraint stock_move_line_lot_fk foreign key (tenant_id, lot_id) references inv.lot (tenant_id, id),
    constraint stock_move_line_original_fk foreign key (tenant_id, original_line_id) references inv.stock_move_line (tenant_id, id)
);

create unique index stock_move_line_move_no_uq on inv.stock_move_line (tenant_id, stock_move_id, line_no);
create index stock_move_line_item_idx on inv.stock_move_line (tenant_id, item_id);
create index stock_move_line_lot_idx on inv.stock_move_line (tenant_id, lot_id);
create index stock_move_line_original_idx on inv.stock_move_line (tenant_id, original_line_id);
create index stock_move_line_location_idx on inv.stock_move_line (tenant_id, location_id) where location_id is not null;

alter table inv.stock_move_line enable row level security;
alter table inv.stock_move_line force row level security;
create policy stock_move_line_tenant_isolation on inv.stock_move_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger stock_move_line_forbid_change_when_header_posted
    before insert or update or delete on inv.stock_move_line
    for each row execute function plt.forbid_line_change_when_header_posted('inv.stock_move', 'stock_move_id');

comment on table inv.stock_move_line is 'Dòng phiếu kho: mặt hàng, số lượng (và quy đổi cơ sở), vị trí, lô, giá trị; dòng xuất nhận giá trị lúc ghi sổ theo phương pháp giá';

create table inv.stock_balance (
    id                uuid          primary key,
    tenant_id         uuid          not null,
    item_id           uuid          not null,
    warehouse_id      uuid          not null,
    quantity          numeric(19,4) not null check (quantity >= 0),
    value             numeric(19,0) not null check (value >= 0),
    reserved_quantity numeric(19,4) not null check (reserved_quantity >= 0),
    last_move_at      timestamptz,
    version           bigint        not null,
    created_at        timestamptz   not null,
    created_by        uuid          not null,
    updated_at        timestamptz   not null,
    updated_by        uuid          not null,
    constraint stock_balance_reserved_ck check (reserved_quantity <= quantity),
    constraint stock_balance_zero_value_ck check (quantity > 0 or value = 0)
);

create unique index stock_balance_item_warehouse_uq on inv.stock_balance (tenant_id, item_id, warehouse_id);
create index stock_balance_warehouse_idx on inv.stock_balance (tenant_id, warehouse_id);

alter table inv.stock_balance enable row level security;
alter table inv.stock_balance force row level security;
create policy stock_balance_tenant_isolation on inv.stock_balance
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on inv.stock_balance from mep_app;

comment on table inv.stock_balance is 'Tồn theo mặt hàng × kho (ADR 0046): số lượng, giá trị, số đang giữ; dòng khóa FOR UPDATE của mọi biến động và giữ hàng; chỉ đổi khi ghi sổ phiếu kho và giữ, nhả hàng';

create table inv.stock_location_balance (
    id           uuid          primary key,
    tenant_id    uuid          not null,
    item_id      uuid          not null,
    warehouse_id uuid          not null,
    location_id  uuid,
    lot_id       uuid,
    serial       boolean       not null,             -- lô là serial: tồn tối đa 1
    quantity     numeric(19,4) not null check (quantity >= 0),
    version      bigint        not null,
    created_at   timestamptz   not null,
    created_by   uuid          not null,
    updated_at   timestamptz   not null,
    updated_by   uuid          not null,
    constraint stock_location_balance_serial_ck check (not serial or quantity <= 1),
    constraint stock_location_balance_lot_fk foreign key (tenant_id, lot_id) references inv.lot (tenant_id, id)
);

create unique index stock_location_balance_uq on inv.stock_location_balance
    (tenant_id, item_id, warehouse_id, location_id, lot_id) nulls not distinct;
create index stock_location_balance_lot_idx on inv.stock_location_balance (tenant_id, lot_id);
create index stock_location_balance_location_idx on inv.stock_location_balance (tenant_id, location_id) where location_id is not null;

alter table inv.stock_location_balance enable row level security;
alter table inv.stock_location_balance force row level security;
create policy stock_location_balance_tenant_isolation on inv.stock_location_balance
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on inv.stock_location_balance from mep_app;

comment on table inv.stock_location_balance is 'Tồn theo mặt hàng × kho × vị trí × lô (vị trí, lô có thể trống); serial tồn tối đa 1; chỉ đổi khi ghi sổ phiếu kho';

create table inv.cost_layer (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    seq                bigint        generated always as identity, -- thứ tự nhập: xuất FIFO lấy lớp có seq nhỏ nhất
    item_id            uuid          not null,
    warehouse_id       uuid          not null,
    source_line_id     uuid,                         -- dòng phiếu kho tạo lớp; trống với lớp dựng lại khi đổi sang FIFO
    received_at        date          not null,       -- ngày phiếu tạo lớp
    quantity           numeric(19,4) not null check (quantity > 0),
    remaining_quantity numeric(19,4) not null check (remaining_quantity >= 0),
    value              numeric(19,0) not null check (value >= 0),
    remaining_value    numeric(19,0) not null check (remaining_value >= 0),
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint cost_layer_remaining_ck check (remaining_quantity <= quantity and remaining_value <= value),
    constraint cost_layer_zero_value_ck check (remaining_quantity > 0 or remaining_value = 0),
    constraint cost_layer_source_line_fk foreign key (tenant_id, source_line_id) references inv.stock_move_line (tenant_id, id)
);

create index cost_layer_open_idx on inv.cost_layer (tenant_id, item_id, warehouse_id, seq) where remaining_quantity > 0;
create index cost_layer_source_line_idx on inv.cost_layer (tenant_id, source_line_id);

alter table inv.cost_layer enable row level security;
alter table inv.cost_layer force row level security;
create policy cost_layer_tenant_isolation on inv.cost_layer
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on inv.cost_layer from mep_app;

comment on table inv.cost_layer is 'Lớp giá FIFO theo mặt hàng × kho (ADR 0046): mỗi lần nhập một lớp, xuất lấy lớp cũ nhất (seq); chỉ dùng khi phương pháp là FIFO';

create table inv.reservation (
    id                uuid          primary key,
    tenant_id         uuid          not null,
    item_id           uuid          not null,
    warehouse_id      uuid          not null,
    source_doc_type   varchar(30)   not null,
    source_doc_id     uuid          not null,
    source_line_id    uuid          not null,
    quantity          numeric(19,4) not null check (quantity >= 0),          -- tổng đã giữ (đơn vị cơ sở)
    released_quantity numeric(19,4) not null check (released_quantity >= 0), -- phần đã nhả (giao hàng, đóng đơn)
    status            text          not null check (status in ('ACTIVE', 'CLOSED')),
    version           bigint        not null,
    created_at        timestamptz   not null,
    created_by        uuid          not null,
    updated_at        timestamptz   not null,
    updated_by        uuid          not null,
    constraint reservation_released_ck check (released_quantity <= quantity),
    constraint reservation_closed_ck check (status = 'ACTIVE' or released_quantity = quantity)
);

create unique index reservation_source_line_uq on inv.reservation (tenant_id, source_doc_type, source_line_id);
create index reservation_source_doc_idx on inv.reservation (tenant_id, source_doc_type, source_doc_id);
create index reservation_item_warehouse_idx on inv.reservation (tenant_id, item_id, warehouse_id) where status = 'ACTIVE';

alter table inv.reservation enable row level security;
alter table inv.reservation force row level security;
create policy reservation_tenant_isolation on inv.reservation
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on inv.reservation from mep_app;

comment on table inv.reservation is 'Giữ hàng của một dòng chứng từ nguồn (đơn bán; ADR 0046): phần còn giữ = quantity − released_quantity, cộng vào stock_balance.reserved_quantity; ATP = tồn − đang giữ';
