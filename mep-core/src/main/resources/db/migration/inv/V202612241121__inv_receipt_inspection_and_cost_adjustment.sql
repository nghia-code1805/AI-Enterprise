-- GĐ 2 lát 2 (mua): số không đạt kiểm tra đầu vào trên dòng phiếu nhập mua (D-8) và bản ghi điều chỉnh giá trị tồn theo hóa
-- đơn mua inv.cost_adjustment (ADR 0046, ADR 0048, D-4; thiết kế GĐ 2 mục 4.3).

-- ---------------------------------------------------------------- inv.stock_move_line: kiểm tra đầu vào

alter table inv.stock_move_line
    add column rejected_quantity      numeric(19,4) check (rejected_quantity > 0),
    add column rejected_base_quantity numeric(19,4) check (rejected_base_quantity > 0),
    add column inspection_note        text,
    add constraint stock_move_line_rejected_ck check ((rejected_quantity is null) = (rejected_base_quantity is null));

comment on column inv.stock_move_line.rejected_quantity is 'Số không đạt kiểm tra đầu vào theo đơn vị của dòng (chỉ dòng nhập mua): không vào kho, đơn mua trừ vào phần còn lại';
comment on column inv.stock_move_line.rejected_base_quantity is 'Số không đạt theo đơn vị cơ sở';
comment on column inv.stock_move_line.inspection_note is 'Ghi chú kiểm tra đầu vào';

-- ---------------------------------------------------------------- inv.cost_adjustment

create table inv.cost_adjustment (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    item_id            uuid          not null,         -- id của md.item
    warehouse_id       uuid          not null,         -- id của md.warehouse: kho của dòng phiếu nhập
    stock_move_line_id uuid          not null,         -- dòng phiếu nhập được điều chỉnh
    source_doc_type    varchar(30)   not null,         -- chứng từ gây điều chỉnh (SUPPLIER_INVOICE)
    source_doc_id      uuid          not null,
    source_line_id     uuid          not null,         -- dòng của chứng từ đó: mỗi dòng điều chỉnh một lần
    costing_method     text          not null check (costing_method in ('MOVING_AVERAGE', 'FIFO')),
    adjusted_on        date          not null,         -- ngày chứng từ gây điều chỉnh
    delta              numeric(19,0) not null,         -- chênh lệch giá trị (âm hoặc dương)
    stock_amount       numeric(19,0) not null,         -- phần vào giá trị tồn
    issued_amount      numeric(19,0) not null,         -- phần của hàng đã xuất: bên mua ghi 632
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint cost_adjustment_split_ck check (delta = stock_amount + issued_amount),
    constraint cost_adjustment_line_fk foreign key (tenant_id, stock_move_line_id)
        references inv.stock_move_line (tenant_id, id)
);

create unique index cost_adjustment_source_line_uq on inv.cost_adjustment (tenant_id, source_doc_type, source_line_id);
create index cost_adjustment_line_idx on inv.cost_adjustment (tenant_id, stock_move_line_id);
create index cost_adjustment_item_warehouse_idx on inv.cost_adjustment (tenant_id, item_id, warehouse_id);

alter table inv.cost_adjustment enable row level security;
alter table inv.cost_adjustment force row level security;
create policy cost_adjustment_tenant_isolation on inv.cost_adjustment
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on inv.cost_adjustment from mep_app;
create trigger cost_adjustment_append_only before update or delete on inv.cost_adjustment
    for each row execute function plt.append_only();
create trigger cost_adjustment_forbid_truncate before truncate on inv.cost_adjustment
    for each statement execute function plt.append_only();

comment on table inv.cost_adjustment is 'Điều chỉnh giá trị tồn theo chênh lệch giá hóa đơn mua so với giá tạm của phiếu nhập (ADR 0048, D-4): phần còn tồn cộng vào giá trị tồn (và lớp FIFO của dòng nhập), phần đã xuất trả về bên mua ghi 632; chỉ thêm';
