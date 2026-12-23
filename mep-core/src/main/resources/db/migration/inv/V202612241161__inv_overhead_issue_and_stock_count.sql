-- Xuất dùng chung (INV-OH) và kiểm kê kho (INV-ADJ) — GĐ 2 lát 5b, thiết kế GĐ 2 mục 4.6, 4.7 và 19 — module inventory, schema inv.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.

-- ---------------------------------------------------------------- dòng phiếu xuất dùng chung

alter table inv.stock_move_line
    add column expense_account            varchar(20),   -- tài khoản chịu chi phí (627, 641, 642) hoặc 242 khi phân bổ nhiều kỳ
    add column expense_org_unit_id        uuid,          -- đơn vị chịu chi phí; id của md.org_unit
    add column allocation_months          integer,       -- số tháng phân bổ, chỉ khi qua 242
    add column allocation_start           date,          -- ngày đầu tháng phân bổ đầu tiên
    add column allocation_expense_account varchar(20);   -- tài khoản chi phí được phân bổ vào (627, 641, 642)

alter table inv.stock_move_line
    add constraint stock_move_line_expense_ck check (
        (expense_account is null) = (expense_org_unit_id is null)
        and (expense_account is null or expense_account ~ '^(627|641|642|242)')),
    add constraint stock_move_line_allocation_ck check (
        coalesce(starts_with(expense_account, '242'), false) = (allocation_months is not null)
        and (allocation_months is null) = (allocation_start is null)
        and (allocation_months is null) = (allocation_expense_account is null)
        and (allocation_months is null or allocation_months between 2 and 120)
        and (allocation_start is null or allocation_start = date_trunc('month', allocation_start)::date)
        and (allocation_expense_account is null or allocation_expense_account ~ '^(627|641|642)'));

comment on column inv.stock_move_line.expense_account is 'Chỉ dòng phiếu xuất dùng chung (move_type OVERHEAD): tài khoản Nợ của INV-OH';

-- ---------------------------------------------------------------- inv.stock_count

create table inv.stock_count (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    org_unit_id      uuid          not null,         -- đơn vị của kho
    doc_date         date          not null,
    doc_no           varchar(30),                    -- KK-<năm>-<6 chữ số>, cấp khi duyệt
    status           text          not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                           -- không dùng: kiểm sai thì kiểm kê lại
    retention_class  varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,
    content_hash     char(64),
    warehouse_id     uuid          not null,         -- id của md.warehouse, không phải kho hàng gửi bán
    note             varchar(500),
    shortage_total   numeric(19,0) not null check (shortage_total >= 0), -- giá trị thiếu (VND), có khi ghi sổ
    surplus_total    numeric(19,0) not null check (surplus_total >= 0),  -- giá trị thừa (VND), có khi ghi sổ
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint stock_count_no_reversal_ck check (reversal_of_id is null),
    constraint stock_count_tenant_id_uq unique (tenant_id, id)
);

create unique index stock_count_doc_no_uq on inv.stock_count (tenant_id, doc_no) where doc_no is not null;
create index stock_count_date_idx on inv.stock_count (tenant_id, doc_date);
create index stock_count_warehouse_idx on inv.stock_count (tenant_id, warehouse_id, status);

alter table inv.stock_count enable row level security;
alter table inv.stock_count force row level security;
create policy stock_count_tenant_isolation on inv.stock_count
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger stock_count_forbid_delete before delete on inv.stock_count
    for each row execute function plt.forbid_delete_unless_draft();
create trigger stock_count_forbid_change_when_posted before update on inv.stock_count
    for each row execute function plt.forbid_change_when_posted();
create trigger stock_count_forbid_status_regression before update on inv.stock_count
    for each row execute function plt.forbid_status_regression();

comment on table inv.stock_count is 'Biên bản kiểm kê STOCK_COUNT (KK) của một kho: số hệ thống chép lúc lập, số đếm do người kiểm nhập; duyệt đủ hai cấp thì tự điều chỉnh tồn và phát INV-ADJ (D-16), số hệ thống đã đổi thì bị từ chối';

create table inv.stock_count_line (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    stock_count_id   uuid          not null,
    line_no          integer       not null check (line_no > 0),
    item_id          uuid          not null,         -- id của md.item
    location_id      uuid,                           -- id của md.location; trống: chưa xếp vị trí
    lot_id           uuid,
    system_quantity  numeric(19,4) not null check (system_quantity >= 0), -- tồn của (mặt hàng, vị trí, lô) lúc chép, đơn vị cơ sở
    counted_quantity numeric(19,4) check (counted_quantity >= 0),         -- số đếm thực tế; trống: chưa đếm
    unit_cost        numeric(19,4) check (unit_cost >= 0), -- giá nhập của hàng thừa khi mặt hàng không còn tồn để lấy giá bình quân
    amount           numeric(19,0) check (amount >= 0),    -- giá trị chênh lệch (VND), có khi ghi sổ
    note             varchar(500),
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint stock_count_line_tenant_id_uq unique (tenant_id, id),
    constraint stock_count_line_count_fk foreign key (tenant_id, stock_count_id) references inv.stock_count (tenant_id, id),
    constraint stock_count_line_lot_fk foreign key (tenant_id, lot_id) references inv.lot (tenant_id, id)
);

create unique index stock_count_line_no_uq on inv.stock_count_line (tenant_id, stock_count_id, line_no);
create index stock_count_line_item_idx on inv.stock_count_line (tenant_id, item_id);
create index stock_count_line_lot_idx on inv.stock_count_line (tenant_id, lot_id);

alter table inv.stock_count_line enable row level security;
alter table inv.stock_count_line force row level security;
create policy stock_count_line_tenant_isolation on inv.stock_count_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger stock_count_line_forbid_change_when_header_posted
    before insert or update or delete on inv.stock_count_line
    for each row execute function plt.forbid_line_change_when_header_posted('inv.stock_count', 'stock_count_id');

comment on table inv.stock_count_line is 'Dòng kiểm kê: một chỗ để hàng (mặt hàng, vị trí, lô), số hệ thống và số đếm theo đơn vị cơ sở; chênh lệch là số đếm trừ số hệ thống';
