-- Hóa đơn thu nhập khác, ví dụ bán máy cũ (đợt bổ sung lát 3c, ADR 0069) — module sales, schema sal. Cùng bảng với hóa đơn bán, dòng ghi
-- tay ở bảng riêng vì không có lần giao hàng, đơn bán hay mặt hàng. Hóa đơn cũ đều là GOODS.

alter table sal.invoice
    add column kind text not null default 'GOODS' check (kind in ('GOODS', 'OTHER_INCOME'));

comment on column sal.invoice.kind is 'GOODS: hóa đơn bán hàng theo lần giao; OTHER_INCOME: hóa đơn thu nhập khác vào 711, dòng ở sal.invoice_income_line. Không đổi sau khi lập';

create table sal.invoice_income_line (
    id           uuid          primary key,
    tenant_id    uuid          not null,
    invoice_id   uuid          not null,
    line_no      integer       not null check (line_no > 0),
    description  varchar(500)  not null,                          -- in trên hóa đơn điện tử
    unit         varchar(50)   not null,
    quantity     numeric(19,4) not null check (quantity > 0),
    unit_price   numeric(19,4) not null check (unit_price >= 0),  -- VND trước thuế
    amount       numeric(19,0) not null check (amount >= 0),
    vat_category text          not null check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED')),
    vat_rate     numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100),
    vat_amount   numeric(19,0) not null check (vat_amount >= 0),
    account_code varchar(20)   not null check (account_code like '711%'),
    version      bigint        not null,
    created_at   timestamptz   not null,
    created_by   uuid          not null,
    updated_at   timestamptz   not null,
    updated_by   uuid          not null,
    constraint invoice_income_line_tenant_id_uq unique (tenant_id, id),
    constraint invoice_income_line_invoice_fk foreign key (tenant_id, invoice_id) references sal.invoice (tenant_id, id)
);

create unique index invoice_income_line_no_uq on sal.invoice_income_line (tenant_id, invoice_id, line_no);

alter table sal.invoice_income_line enable row level security;
alter table sal.invoice_income_line force row level security;
create policy invoice_income_line_tenant_isolation on sal.invoice_income_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger invoice_income_line_forbid_change_when_header_posted
    before insert or update or delete on sal.invoice_income_line
    for each row execute function plt.forbid_line_change_when_header_posted('sal.invoice', 'invoice_id');

comment on table sal.invoice_income_line is 'Dòng ghi tay của hóa đơn thu nhập khác (ADR 0069): diễn giải, đơn vị tính, số lượng, đơn giá, loại thuế và tài khoản 711';
