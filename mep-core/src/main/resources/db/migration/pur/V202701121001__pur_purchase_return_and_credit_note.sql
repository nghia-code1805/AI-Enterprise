-- Hàng trả nhà cung cấp và giảm giá (ADR 0068, bổ sung lát 2b).

-- Số đã trả và đã giảm của từng lần nhận. Giá tạm cộng dồn của bốn phần (nhập, trả, lên hóa đơn, giảm) luôn khép lại số ở 3388.
alter table pur.receipt_line
    add column returned_quantity numeric(19,4) not null default 0 check (returned_quantity >= 0),
    add column returned_amount   numeric(19,0) not null default 0 check (returned_amount >= 0),
    add column credited_quantity numeric(19,4) not null default 0 check (credited_quantity >= 0),
    add column credited_amount   numeric(19,0) not null default 0 check (credited_amount >= 0);
-- Hóa đơn gồm cả phần đã trả thì giá tạm của hóa đơn có thể lệch vài đồng vì làm tròn; chỉ số lượng là giới hạn thật.
alter table pur.receipt_line drop constraint receipt_line_invoiced_ck;
alter table pur.receipt_line drop constraint receipt_line_reversed_ck;
alter table pur.receipt_line add constraint receipt_line_quantities_ck check (
    invoiced_quantity <= base_quantity and returned_quantity <= base_quantity and credited_quantity <= invoiced_quantity);
alter table pur.receipt_line add constraint receipt_line_reversed_ck check (
    not reversed or (invoiced_quantity = 0 and returned_quantity = 0));
comment on column pur.receipt_line.returned_quantity is 'Số đã xuất trả nhà cung cấp (đơn vị cơ sở), không gồm phiếu xuất trả đã đảo';
comment on column pur.receipt_line.credited_quantity is 'Số đã giảm công nợ do trả hàng (đơn vị cơ sở), không gồm chứng từ đã đảo';

create table pur.purchase_return_line (
    id                    uuid          primary key,
    tenant_id             uuid          not null,
    receipt_line_id       uuid          not null,
    stock_move_id         uuid          not null,    -- id của inv.stock_move (phiếu xuất trả)
    stock_move_line_id    uuid          not null,    -- id của inv.stock_move_line
    item_id               uuid          not null,    -- id của md.item
    org_unit_id           uuid          not null,    -- đơn vị của kho xuất
    returned_on           date          not null,
    base_quantity         numeric(19,4) not null check (base_quantity > 0),
    provisional_amount    numeric(19,0) not null check (provisional_amount >= 0), -- giá tạm của phần trả (Nợ 3388)
    cost_amount           numeric(19,0) not null check (cost_amount >= 0),        -- giá xuất kho (Có nhóm hàng)
    reversed              boolean       not null,    -- phiếu xuất trả đã bị đảo
    version               bigint        not null,
    created_at            timestamptz   not null,
    created_by            uuid          not null,
    updated_at            timestamptz   not null,
    updated_by            uuid          not null,
    constraint purchase_return_line_receipt_fk foreign key (tenant_id, receipt_line_id) references pur.receipt_line (tenant_id, id)
);
create unique index purchase_return_line_stock_move_line_uq on pur.purchase_return_line (tenant_id, stock_move_line_id);
create index purchase_return_line_stock_move_idx on pur.purchase_return_line (tenant_id, stock_move_id);
create index purchase_return_line_receipt_idx on pur.purchase_return_line (tenant_id, receipt_line_id);
create index purchase_return_line_date_idx on pur.purchase_return_line (tenant_id, returned_on);
alter table pur.purchase_return_line enable row level security;
alter table pur.purchase_return_line force row level security;
create policy purchase_return_line_tenant_isolation on pur.purchase_return_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on pur.purchase_return_line from mep_app;
comment on table pur.purchase_return_line is 'Dòng phiếu xuất trả hàng nhà cung cấp đã ghi sổ: lần nhận, số lượng, giá tạm và giá xuất kho; phần chênh vào 632 (PUR-RET)';

create table pur.supplier_credit_note (
    id                    uuid          primary key,
    tenant_id             uuid          not null,
    org_unit_id           uuid          not null,    -- đơn vị của hóa đơn gốc
    doc_date              date          not null,    -- ngày hạch toán
    doc_no                varchar(30),               -- GCN-<năm>-<6 chữ số>, cấp khi duyệt
    status                text          not null default 'DRAFT'
                          check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id        uuid,
    retention_class       varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until       date,
    content_hash          char(64),
    kind                  text          not null check (kind in ('RETURN', 'ALLOWANCE')),
    supplier_invoice_id   uuid          not null,    -- hóa đơn gốc; khóa ngoại ở dòng, vì chứng từ này không phải dòng của hóa đơn
    supplier_id           uuid          not null,    -- id của md.supplier, chép từ hóa đơn gốc
    invoice_series        varchar(20),               -- ký hiệu hóa đơn điều chỉnh của nhà cung cấp
    invoice_no            varchar(50)   not null,    -- số hóa đơn điều chỉnh
    invoice_date          date          not null,
    description           text          not null,
    provisional_amount    numeric(19,0) not null check (provisional_amount >= 0), -- giá tạm của hàng trả (Có 3388)
    amount                numeric(19,0) not null check (amount >= 0),             -- tiền giảm trước thuế
    vat_amount            numeric(19,0) not null check (vat_amount >= 0),
    total_amount          numeric(19,0) not null check (total_amount > 0),        -- giảm phải trả (Nợ 331)
    version               bigint        not null,
    created_at            timestamptz   not null,
    created_by            uuid          not null,
    updated_at            timestamptz   not null,
    updated_by            uuid          not null,
    constraint supplier_credit_note_total_ck check (total_amount = amount + vat_amount),
    constraint supplier_credit_note_provisional_ck check (kind = 'RETURN' or provisional_amount = 0),
    constraint supplier_credit_note_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint supplier_credit_note_tenant_id_uq unique (tenant_id, id),
    constraint supplier_credit_note_reversal_fk foreign key (tenant_id, reversal_of_id)
        references pur.supplier_credit_note (tenant_id, id)
);
create unique index supplier_credit_note_doc_no_uq on pur.supplier_credit_note (tenant_id, doc_no) where doc_no is not null;
create unique index supplier_credit_note_reversal_uq on pur.supplier_credit_note (tenant_id, reversal_of_id);
create index supplier_credit_note_date_idx on pur.supplier_credit_note (tenant_id, doc_date);
create index supplier_credit_note_invoice_idx on pur.supplier_credit_note (tenant_id, supplier_invoice_id);
-- Không duy nhất, cùng lý do với hóa đơn mua (TK-134).
create index supplier_credit_note_number_idx on pur.supplier_credit_note
    (tenant_id, supplier_id, lower(coalesce(invoice_series, '')), lower(invoice_no));
alter table pur.supplier_credit_note enable row level security;
alter table pur.supplier_credit_note force row level security;
create policy supplier_credit_note_tenant_isolation on pur.supplier_credit_note
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger supplier_credit_note_forbid_delete before delete on pur.supplier_credit_note
    for each row execute function plt.forbid_delete_unless_draft();
create trigger supplier_credit_note_forbid_change_when_posted before update on pur.supplier_credit_note
    for each row execute function plt.forbid_change_when_posted();
create trigger supplier_credit_note_forbid_status_regression before update on pur.supplier_credit_note
    for each row execute function plt.forbid_status_regression();
comment on table pur.supplier_credit_note is 'Chứng từ giảm công nợ nhà cung cấp SUPPLIER_CREDIT_NOTE (GCN, ADR 0068): trả hàng hoặc giảm giá trên đúng một hóa đơn hàng hóa; duyệt đủ cấp phát PUR-CN';

create table pur.supplier_credit_note_line (
    id                       uuid          primary key,
    tenant_id                uuid          not null,
    supplier_credit_note_id  uuid          not null,
    line_no                  integer       not null check (line_no > 0),
    supplier_invoice_line_id uuid          not null,
    receipt_line_id          uuid          not null,   -- chép từ dòng hóa đơn
    stock_move_line_id       uuid          not null,   -- id của inv.stock_move_line, chép từ dòng hóa đơn
    item_id                  uuid          not null,   -- id của md.item
    quantity                 numeric(19,4) check (quantity > 0),   -- đơn vị cơ sở; trống khi giảm giá không trả hàng
    amount                   numeric(19,0) not null check (amount >= 0),
    vat_rate                 numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100), -- thuế suất của dòng hóa đơn gốc
    vat_amount               numeric(19,0) not null check (vat_amount >= 0),
    provisional_amount       numeric(19,0) not null check (provisional_amount >= 0),
    stock_adjustment         numeric(19,0),            -- giảm giá: phần vào giá trị tồn, có dấu, đặt lúc duyệt đủ cấp
    issued_adjustment        numeric(19,0),            -- giảm giá: phần của hàng đã xuất (632), có dấu, đặt lúc duyệt đủ cấp
    version                  bigint        not null,
    created_at               timestamptz   not null,
    created_by               uuid          not null,
    updated_at               timestamptz   not null,
    updated_by               uuid          not null,
    constraint supplier_credit_note_line_adjustment_ck check ((stock_adjustment is null) = (issued_adjustment is null)),
    constraint supplier_credit_note_line_note_fk foreign key (tenant_id, supplier_credit_note_id)
        references pur.supplier_credit_note (tenant_id, id),
    constraint supplier_credit_note_line_invoice_line_fk foreign key (tenant_id, supplier_invoice_line_id)
        references pur.supplier_invoice_line (tenant_id, id),
    constraint supplier_credit_note_line_receipt_fk foreign key (tenant_id, receipt_line_id) references pur.receipt_line (tenant_id, id)
);
create unique index supplier_credit_note_line_no_uq on pur.supplier_credit_note_line (tenant_id, supplier_credit_note_id, line_no);
create index supplier_credit_note_line_invoice_line_idx on pur.supplier_credit_note_line (tenant_id, supplier_invoice_line_id);
create index supplier_credit_note_line_receipt_idx on pur.supplier_credit_note_line (tenant_id, receipt_line_id);
alter table pur.supplier_credit_note_line enable row level security;
alter table pur.supplier_credit_note_line force row level security;
create policy supplier_credit_note_line_tenant_isolation on pur.supplier_credit_note_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger supplier_credit_note_line_forbid_change_when_header_posted
    before insert or update or delete on pur.supplier_credit_note_line
    for each row execute function plt.forbid_line_change_when_header_posted('pur.supplier_credit_note', 'supplier_credit_note_id');
comment on table pur.supplier_credit_note_line is 'Dòng chứng từ giảm công nợ: dòng hóa đơn gốc, số lượng trả (trống khi chỉ giảm giá), tiền giảm trước thuế và thuế theo thuế suất gốc';
