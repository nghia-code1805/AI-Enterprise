-- Mã vạch của nhà sản xuất trên mặt hàng (GĐ 5 lát 5b, KN-4): mã trên thùng khác mã trên hộp nên mỗi mã gắn một đơn vị tính.

create table md.item_barcode (
    id          uuid          primary key,
    tenant_id   uuid          not null,
    item_id     uuid          not null,
    uom_id      uuid          not null,             -- đơn vị cơ sở hoặc một đơn vị quy đổi của mặt hàng
    code        varchar(100)  not null,             -- so đúng từng ký tự, như đầu đọc trả về
    status      text          not null,             -- ACTIVE | INACTIVE
    version     bigint        not null,
    created_at  timestamptz   not null,
    created_by  uuid          not null,
    updated_at  timestamptz   not null,
    updated_by  uuid          not null,
    constraint item_barcode_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint item_barcode_item_fk foreign key (tenant_id, item_id) references md.item (tenant_id, id),
    constraint item_barcode_uom_fk foreign key (tenant_id, uom_id) references md.uom (tenant_id, id)
);

-- Một mã đang dùng chỉ thuộc một mặt hàng.
create unique index item_barcode_active_uq on md.item_barcode (tenant_id, code) where status = 'ACTIVE';
create index item_barcode_item_ix on md.item_barcode (tenant_id, item_id);
create index item_barcode_uom_ix on md.item_barcode (tenant_id, uom_id);

comment on table md.item_barcode is 'Mã vạch của mặt hàng theo đơn vị tính; không xóa, chỉ ngừng dùng';

alter table md.item_barcode enable row level security;
alter table md.item_barcode force row level security;
create policy item_barcode_tenant_isolation on md.item_barcode
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.item_barcode from mep_app;
