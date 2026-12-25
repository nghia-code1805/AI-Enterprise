-- Phụ tùng, dịch vụ thuê ngoài và chi phí của phiếu bảo trì (GĐ 5 lát 4b, thiết kế lát 4 mục 6).
-- Tiền ở đây chỉ chép lại của phiếu xuất dùng chung (INV-OH) và hóa đơn dịch vụ (PUR-SVC) đã ghi sổ; phiếu bảo trì không sinh bút toán.

alter table mnt.maintenance_plan add column parts_warehouse_id uuid;   -- kho lấy phụ tùng (md.warehouse)

alter table mnt.maintenance_order
    add column parts_warehouse_id uuid,                                -- kho lấy phụ tùng (md.warehouse)
    add column capital_doc_no varchar(50) check (capital_doc_no <> ''); -- sửa chữa lớn: số chứng từ 242 hoặc ghi tăng, chỉ để tra cứu

create table mnt.maintenance_plan_part (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    maintenance_plan_id  uuid          not null,
    line_no              integer       not null check (line_no > 0),
    item_id              uuid          not null,             -- nguyên vật liệu hoặc công cụ (md.item)
    quantity             numeric(19,4) not null check (quantity >= 0), -- theo đơn vị cơ sở; 0 là đã bỏ khỏi danh sách
    expense_account      varchar(20)   check (expense_account ~ '^(627|641|642)'), -- trống thì gợi ý theo nhóm hàng
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint maintenance_plan_part_plan_fk foreign key (tenant_id, maintenance_plan_id)
        references mnt.maintenance_plan (tenant_id, id)
);
create unique index maintenance_plan_part_item_uq on mnt.maintenance_plan_part (tenant_id, maintenance_plan_id, item_id);
create index maintenance_plan_part_item_idx on mnt.maintenance_plan_part (tenant_id, item_id);
alter table mnt.maintenance_plan_part enable row level security;
alter table mnt.maintenance_plan_part force row level security;
create policy maintenance_plan_part_tenant_isolation on mnt.maintenance_plan_part
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mnt.maintenance_plan_part from mep_app;
comment on table mnt.maintenance_plan_part is 'Phụ tùng dự kiến của kế hoạch, chép sang phiếu lúc lập';

create table mnt.order_part (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    maintenance_order_id uuid          not null,
    line_no              integer       not null check (line_no > 0),
    item_id              uuid          not null,
    quantity             numeric(19,4) not null check (quantity >= 0), -- theo đơn vị cơ sở; 0 là đã bỏ khỏi danh sách
    expense_account      varchar(20)   check (expense_account ~ '^(627|641|642)'),
    issued_quantity      numeric(19,4) not null default 0 check (issued_quantity >= 0), -- đã xuất trừ đã đảo
    issued_amount        numeric(19,0) not null default 0 check (issued_amount >= 0),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint order_part_tenant_id_uq unique (tenant_id, id),
    constraint order_part_issued_ck check (issued_quantity <= quantity),
    constraint order_part_order_fk foreign key (tenant_id, maintenance_order_id)
        references mnt.maintenance_order (tenant_id, id)
);
create unique index order_part_item_uq on mnt.order_part (tenant_id, maintenance_order_id, item_id);
create index order_part_item_idx on mnt.order_part (tenant_id, item_id);
alter table mnt.order_part enable row level security;
alter table mnt.order_part force row level security;
create policy order_part_tenant_isolation on mnt.order_part
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on mnt.order_part from mep_app;
comment on table mnt.order_part is 'Phụ tùng cần của phiếu bảo trì; thủ kho chỉ xuất được đúng danh sách này (TK-55)';

create table mnt.order_part_issue (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    maintenance_order_id uuid          not null,
    order_part_id        uuid          not null,
    stock_move_id        uuid          not null,             -- phiếu xuất hoặc phiếu đảo (inv.stock_move)
    stock_move_line_id   uuid          not null,
    issued_on            date          not null,             -- ngày của phiếu kho
    base_quantity        numeric(19,4) not null check (base_quantity <> 0), -- phiếu đảo mang số âm
    amount               numeric(19,0) not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    constraint order_part_issue_order_fk foreign key (tenant_id, maintenance_order_id)
        references mnt.maintenance_order (tenant_id, id),
    constraint order_part_issue_part_fk foreign key (tenant_id, order_part_id) references mnt.order_part (tenant_id, id)
);
create unique index order_part_issue_line_uq on mnt.order_part_issue (tenant_id, stock_move_line_id);
create index order_part_issue_order_idx on mnt.order_part_issue (tenant_id, maintenance_order_id);
create index order_part_issue_part_idx on mnt.order_part_issue (tenant_id, order_part_id);
alter table mnt.order_part_issue enable row level security;
alter table mnt.order_part_issue force row level security;
create policy order_part_issue_tenant_isolation on mnt.order_part_issue
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke update, delete, truncate on mnt.order_part_issue from mep_app;
comment on table mnt.order_part_issue is 'Dòng phiếu xuất phụ tùng đã ghi sổ, kèm giá trị; chỉ thêm';

create table mnt.order_service (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    maintenance_order_id uuid          not null,
    invoice_line_id      uuid          not null,             -- pur.supplier_invoice_service_line
    invoice_doc_no       varchar(30)   not null,             -- số chứng từ hóa đơn mua (HDMV-…)
    invoice_line_no      integer       not null,
    invoice_doc_date     date          not null,
    description          varchar(500)  not null,
    amount               numeric(19,0) not null check (amount >= 0), -- trước thuế
    removed_at           timestamptz,
    removed_by           uuid,
    remove_reason        varchar(500),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint order_service_order_fk foreign key (tenant_id, maintenance_order_id)
        references mnt.maintenance_order (tenant_id, id),
    constraint order_service_removed_ck check ((removed_at is null) = (removed_by is null)
        and (removed_at is null) = (remove_reason is null))
);
-- Một dòng hóa đơn chỉ gắn cho một phiếu (thiết kế mục 6.2).
create unique index order_service_line_uq on mnt.order_service (tenant_id, invoice_line_id) where removed_at is null;
create index order_service_order_idx on mnt.order_service (tenant_id, maintenance_order_id);
alter table mnt.order_service enable row level security;
alter table mnt.order_service force row level security;
create policy order_service_tenant_isolation on mnt.order_service
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke update, delete, truncate on mnt.order_service from mep_app;
grant update (removed_at, removed_by, remove_reason, version, updated_at, updated_by) on mnt.order_service to mep_app;
comment on table mnt.order_service is 'Dòng hóa đơn dịch vụ gắn vào phiếu bảo trì; gắn nhầm thì gỡ kèm lý do';
