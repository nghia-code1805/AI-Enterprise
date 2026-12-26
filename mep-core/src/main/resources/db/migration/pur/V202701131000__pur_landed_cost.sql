-- Chi phí mua hàng nằm trên hóa đơn dịch vụ và chia cho các lần nhận (ADR 0068, bổ sung lát 2c).

-- Dòng chi phí mua hàng không có tài khoản và đơn vị chịu chi phí: tiền vào giá trị tồn của lần nhận, phần đã xuất vào 632.
alter table pur.supplier_invoice_service_line
    add column purpose text not null default 'EXPENSE' check (purpose in ('EXPENSE', 'LANDED_COST')),
    add column allocation_basis text check (allocation_basis in ('VALUE', 'QUANTITY')),
    alter column expense_account drop not null,
    alter column expense_org_unit_id drop not null;
alter table pur.supplier_invoice_service_line add constraint supplier_invoice_service_line_purpose_ck check (
    (purpose = 'EXPENSE' and expense_account is not null and expense_org_unit_id is not null and allocation_basis is null)
    or (purpose = 'LANDED_COST' and expense_account is null and expense_org_unit_id is null and allocation_basis is not null));
comment on column pur.supplier_invoice_service_line.purpose is 'EXPENSE: chi phí theo tài khoản và đơn vị; LANDED_COST: chi phí mua hàng chia cho các lần nhận';
comment on column pur.supplier_invoice_service_line.allocation_basis is 'Cách chia chi phí mua hàng: theo giá tạm (VALUE) hay số lượng (QUANTITY) còn giữ của lần nhận';

alter table pur.receipt_line
    add column landed_cost_amount numeric(19,0) not null default 0 check (landed_cost_amount >= 0);
alter table pur.receipt_line drop constraint receipt_line_reversed_ck;
alter table pur.receipt_line add constraint receipt_line_reversed_ck check (
    not reversed or (invoiced_quantity = 0 and returned_quantity = 0 and landed_cost_amount = 0));
comment on column pur.receipt_line.landed_cost_amount is 'Chi phí mua hàng đã chia vào lần nhận (VND), không gồm hóa đơn đã đảo';

create table pur.landed_cost_allocation (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    supplier_invoice_id uuid          not null,
    service_line_id     uuid          not null,
    line_no             integer       not null check (line_no > 0),   -- thứ tự trong dòng dịch vụ
    receipt_line_id     uuid          not null,
    stock_move_line_id  uuid          not null,   -- id của inv.stock_move_line, chép từ dòng nhận hàng
    item_id             uuid          not null,   -- id của md.item
    amount              numeric(19,0) not null check (amount > 0),    -- VND trước thuế
    stock_adjustment    numeric(19,0),            -- phần vào giá trị tồn, có dấu, đặt lúc duyệt đủ cấp
    issued_adjustment   numeric(19,0),            -- phần của hàng đã xuất (632), có dấu, đặt lúc duyệt đủ cấp
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint landed_cost_allocation_adjustment_ck check ((stock_adjustment is null) = (issued_adjustment is null)),
    constraint landed_cost_allocation_invoice_fk foreign key (tenant_id, supplier_invoice_id)
        references pur.supplier_invoice (tenant_id, id),
    constraint landed_cost_allocation_service_line_fk foreign key (tenant_id, service_line_id)
        references pur.supplier_invoice_service_line (tenant_id, id),
    constraint landed_cost_allocation_receipt_fk foreign key (tenant_id, receipt_line_id) references pur.receipt_line (tenant_id, id)
);
create unique index landed_cost_allocation_no_uq on pur.landed_cost_allocation (tenant_id, service_line_id, line_no);
create index landed_cost_allocation_invoice_idx on pur.landed_cost_allocation (tenant_id, supplier_invoice_id);
create index landed_cost_allocation_receipt_idx on pur.landed_cost_allocation (tenant_id, receipt_line_id);
alter table pur.landed_cost_allocation enable row level security;
alter table pur.landed_cost_allocation force row level security;
create policy landed_cost_allocation_tenant_isolation on pur.landed_cost_allocation
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger landed_cost_allocation_forbid_change_when_header_posted
    before insert or update or delete on pur.landed_cost_allocation
    for each row execute function plt.forbid_line_change_when_header_posted('pur.supplier_invoice', 'supplier_invoice_id');
comment on table pur.landed_cost_allocation is 'Phần chi phí mua hàng của một dòng dịch vụ chia cho một lần nhận hàng, và phần đó vào tồn hay vào 632';
