-- Hàng bán bị trả lại và giảm giá sau bán (GĐ 2 lát 5, thiết kế GĐ 2 mục 6.6, ADR 0048 và 0049) — module sales, schema sal.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.

-- ---------------------------------------------------------------- sal.sales_return

create table sal.sales_return (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    org_unit_id         uuid          not null,      -- đơn vị của hóa đơn gốc
    doc_date            date          not null,
    doc_no              varchar(30),                 -- TL-<năm>-<6 chữ số>, cấp khi duyệt
    status              text          not null default 'DRAFT'
                        check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id      uuid,                        -- không dùng: hóa đơn điều chỉnh đã phát hành không đảo
    retention_class     varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until     date,
    content_hash        char(64),
    kind                text          not null check (kind in ('RETURN', 'ALLOWANCE')), -- trả lại hàng | giảm giá, không có hàng về
    invoice_id          uuid          not null,      -- hóa đơn gốc đã phát hành
    customer_id         uuid          not null,      -- khách hàng của hóa đơn gốc
    warehouse_id        uuid,                        -- kho nhận hàng về, chỉ RETURN (id của md.warehouse)
    reason              text          not null,      -- lý do, in trên hóa đơn điều chỉnh
    amount              numeric(19,0) not null check (amount >= 0),
    vat_amount          numeric(19,0) not null check (vat_amount >= 0),
    total_amount        numeric(19,0) not null check (total_amount > 0),
    einvoice_status     text          check (einvoice_status in ('PENDING_ISSUE', 'ISSUED', 'FAILED')),
    einvoice_job_id     uuid,
    einvoice_series     varchar(20),
    einvoice_no         varchar(20),                 -- số hóa đơn điều chỉnh
    einvoice_date       date,                        -- ngày hóa đơn điều chỉnh = ngày hạch toán SAL-RET
    einvoice_lookup_code varchar(50),
    einvoice_error      varchar(500),
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint sales_return_no_reversal_ck check (reversal_of_id is null),
    constraint sales_return_warehouse_ck check ((kind = 'RETURN') = (warehouse_id is not null)),
    constraint sales_return_total_ck check (total_amount = amount + vat_amount),
    constraint sales_return_einvoice_job_ck check ((einvoice_status is null) = (einvoice_job_id is null)),
    constraint sales_return_einvoice_approved_ck check (einvoice_status is null or status in ('APPROVED', 'POSTED')),
    constraint sales_return_einvoice_issued_ck check (
        (einvoice_status is not distinct from 'ISSUED') = (einvoice_no is not null)
        and (einvoice_no is null) = (einvoice_series is null)
        and (einvoice_no is null) = (einvoice_date is null)),
    constraint sales_return_posted_issued_ck check (status <> 'POSTED' or einvoice_status is not distinct from 'ISSUED'),
    constraint sales_return_tenant_id_uq unique (tenant_id, id)
);

create unique index sales_return_doc_no_uq on sal.sales_return (tenant_id, doc_no) where doc_no is not null;
create unique index sales_return_einvoice_no_uq on sal.sales_return (tenant_id, einvoice_series, einvoice_no) where einvoice_no is not null;
create index sales_return_date_idx on sal.sales_return (tenant_id, doc_date);
create index sales_return_invoice_idx on sal.sales_return (tenant_id, invoice_id, status);
create index sales_return_customer_idx on sal.sales_return (tenant_id, customer_id, status);

alter table sal.sales_return enable row level security;
alter table sal.sales_return force row level security;
create policy sales_return_tenant_isolation on sal.sales_return
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger sales_return_forbid_delete before delete on sal.sales_return
    for each row execute function plt.forbid_delete_unless_draft();
create trigger sales_return_forbid_change_when_posted before update on sal.sales_return
    for each row execute function plt.forbid_change_when_posted();
create trigger sales_return_forbid_status_regression before update on sal.sales_return
    for each row execute function plt.forbid_status_regression();

comment on table sal.sales_return is 'Hàng bán bị trả lại hoặc giảm giá sau bán SALES_RETURN (TL) của một hóa đơn đã phát hành; duyệt đủ cấp thì gửi phát hành hóa đơn điều chỉnh giảm (ADR 0049), phát hành xong mới phát SAL-RET; hàng về kho bằng phiếu nhập SALES_RETURN, độc lập về thời điểm';
comment on column sal.sales_return.invoice_id is 'id của sal.invoice; không khai khóa ngoại sang bảng chứng từ khác: chứng từ này không phải dòng của hóa đơn (hóa đơn đã ghi sổ thì trigger bảo vệ dòng sẽ chặn), khóa ngoại nằm ở dòng qua sal.invoice_line';

create table sal.sales_return_line (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    sales_return_id  uuid          not null,
    line_no          integer       not null check (line_no > 0),
    invoice_line_id  uuid          not null,
    item_id          uuid          not null,         -- id của md.item
    quantity         numeric(19,4) check (quantity > 0), -- đơn vị cơ sở; trống với giảm giá
    amount           numeric(19,0) not null check (amount >= 0),     -- giảm doanh thu, trước thuế
    vat_rate         numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100), -- thuế suất của hóa đơn gốc
    vat_amount       numeric(19,0) not null check (vat_amount >= 0),
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint sales_return_line_tenant_id_uq unique (tenant_id, id),
    constraint sales_return_line_return_id_uq unique (tenant_id, sales_return_id, id),
    constraint sales_return_line_return_fk foreign key (tenant_id, sales_return_id) references sal.sales_return (tenant_id, id),
    constraint sales_return_line_invoice_line_fk foreign key (tenant_id, invoice_line_id) references sal.invoice_line (tenant_id, id)
);

create unique index sales_return_line_no_uq on sal.sales_return_line (tenant_id, sales_return_id, line_no);
create index sales_return_line_invoice_line_idx on sal.sales_return_line (tenant_id, invoice_line_id);

alter table sal.sales_return_line enable row level security;
alter table sal.sales_return_line force row level security;
create policy sales_return_line_tenant_isolation on sal.sales_return_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger sales_return_line_forbid_change_when_header_posted
    before insert or update or delete on sal.sales_return_line
    for each row execute function plt.forbid_line_change_when_header_posted('sal.sales_return', 'sales_return_id');

comment on table sal.sales_return_line is 'Dòng hàng trả lại hoặc giảm giá: một dòng hóa đơn gốc, số lượng trả (đơn vị cơ sở) và số tiền giảm; thuế theo thuế suất của hóa đơn gốc';

-- ---------------------------------------------------------------- sal.return_receipt_line

-- Bảng riêng, không phải cột đếm trên dòng: hàng có thể về sau khi chứng từ đã ghi sổ, lúc đó dòng không sửa được nữa.
create table sal.return_receipt_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    sales_return_id      uuid          not null,
    sales_return_line_id uuid          not null,
    stock_move_id        uuid          not null,     -- id của inv.stock_move (phiếu nhập hàng trả lại)
    stock_move_line_id   uuid          not null,     -- id của inv.stock_move_line
    base_quantity        numeric(19,4) not null check (base_quantity > 0),
    cost_amount          numeric(19,0) not null check (cost_amount >= 0), -- giá vốn nhập lại (VND)
    reversed             boolean       not null,     -- phiếu nhập đã bị đảo
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    constraint return_receipt_line_tenant_id_uq unique (tenant_id, id),
    constraint return_receipt_line_return_line_fk foreign key (tenant_id, sales_return_id, sales_return_line_id)
        references sal.sales_return_line (tenant_id, sales_return_id, id)
);

create unique index return_receipt_line_stock_move_line_uq on sal.return_receipt_line (tenant_id, stock_move_line_id);
create index return_receipt_line_return_idx on sal.return_receipt_line (tenant_id, sales_return_id, sales_return_line_id);
create index return_receipt_line_stock_move_idx on sal.return_receipt_line (tenant_id, stock_move_id);

alter table sal.return_receipt_line enable row level security;
alter table sal.return_receipt_line force row level security;
create policy return_receipt_line_tenant_isolation on sal.return_receipt_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete, truncate on sal.return_receipt_line from mep_app;
grant update (reversed) on sal.return_receipt_line to mep_app;

comment on table sal.return_receipt_line is 'Hàng trả lại đã về kho: mỗi dòng phiếu nhập SALES_RETURN đã ghi sổ một dòng, nhớ số lượng và giá vốn nhập lại; chỉ cột reversed đổi được (phiếu nhập bị đảo)';

-- ---------------------------------------------------------------- sal.einvoice_document: tệp của hóa đơn hoặc của hóa đơn điều chỉnh

alter table sal.einvoice_document alter column invoice_id drop not null;
alter table sal.einvoice_document add column sales_return_id uuid;
alter table sal.einvoice_document add constraint einvoice_document_owner_ck
    check ((invoice_id is null) <> (sales_return_id is null));
alter table sal.einvoice_document add constraint einvoice_document_return_fk
    foreign key (tenant_id, sales_return_id) references sal.sales_return (tenant_id, id);
create unique index einvoice_document_return_uq on sal.einvoice_document (tenant_id, sales_return_id);
