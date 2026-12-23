-- Hóa đơn bán và tệp hóa đơn điện tử (GĐ 2 lát 4, thiết kế GĐ 2 mục 6.5, ADR 0048 và 0049) — module sales, schema sal.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.

-- ---------------------------------------------------------------- sal.invoice

create table sal.invoice (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    org_unit_id         uuid          not null,      -- đơn vị bán hàng (đơn vị của đơn bán)
    doc_date            date          not null,
    doc_no              varchar(30),                 -- HDB-<năm>-<6 chữ số>, cấp khi duyệt; số hóa đơn điện tử là einvoice_no
    status              text          not null default 'DRAFT'
                        check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id      uuid,                        -- không dùng: hóa đơn đã phát hành không đảo (mục 6.5)
    retention_class     varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until     date,
    content_hash        char(64),
    customer_id         uuid          not null,      -- id của md.customer
    description         text          not null,
    payment_term_days   integer       not null check (payment_term_days >= 0), -- số ngày được nợ của khách hàng lúc lập
    amount              numeric(19,0) not null check (amount >= 0),
    vat_amount          numeric(19,0) not null check (vat_amount >= 0),
    total_amount        numeric(19,0) not null check (total_amount > 0),
    einvoice_status     text          check (einvoice_status in ('PENDING_ISSUE', 'ISSUED', 'FAILED')), -- trống: chưa duyệt
    einvoice_job_id     uuid,                        -- id của plt.integration_job đang hoặc đã phát hành hóa đơn này
    einvoice_series     varchar(20),                 -- ký hiệu hóa đơn điện tử
    einvoice_no         varchar(20),                 -- số hóa đơn điện tử
    einvoice_date       date,                        -- ngày hóa đơn điện tử = ngày hạch toán SAL-INV (D-12)
    einvoice_lookup_code varchar(50),                -- mã tra cứu của nhà cung cấp
    einvoice_error      varchar(500),                -- lỗi của lần phát hành gần nhất (FAILED)
    due_date            date,                        -- hạn thu = ngày hóa đơn điện tử + payment_term_days
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint invoice_no_reversal_ck check (reversal_of_id is null),
    constraint invoice_total_ck check (total_amount = amount + vat_amount),
    constraint invoice_einvoice_job_ck check ((einvoice_status is null) = (einvoice_job_id is null)),
    constraint invoice_einvoice_approved_ck check (einvoice_status is null or status in ('APPROVED', 'POSTED')),
    -- Chỉ hóa đơn đã phát hành mới có số và mới được ghi sổ.
    constraint invoice_einvoice_issued_ck check (
        (einvoice_status is not distinct from 'ISSUED') = (einvoice_no is not null)
        and (einvoice_no is null) = (einvoice_series is null)
        and (einvoice_no is null) = (einvoice_date is null)
        and (einvoice_no is null) = (due_date is null)),
    constraint invoice_posted_issued_ck check (status <> 'POSTED' or einvoice_status is not distinct from 'ISSUED'),
    constraint invoice_tenant_id_uq unique (tenant_id, id)
);

create unique index invoice_doc_no_uq on sal.invoice (tenant_id, doc_no) where doc_no is not null;
create unique index invoice_einvoice_no_uq on sal.invoice (tenant_id, einvoice_series, einvoice_no) where einvoice_no is not null;
create index invoice_date_idx on sal.invoice (tenant_id, doc_date);
create index invoice_customer_idx on sal.invoice (tenant_id, customer_id, status);

alter table sal.invoice enable row level security;
alter table sal.invoice force row level security;
create policy invoice_tenant_isolation on sal.invoice
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger invoice_forbid_delete before delete on sal.invoice
    for each row execute function plt.forbid_delete_unless_draft();
create trigger invoice_forbid_change_when_posted before update on sal.invoice
    for each row execute function plt.forbid_change_when_posted();
create trigger invoice_forbid_status_regression before update on sal.invoice
    for each row execute function plt.forbid_status_regression();

comment on table sal.invoice is 'Hóa đơn bán SALES_INVOICE (HDB): lập từ dòng giao hàng chưa lập hóa đơn của một khách hàng; duyệt đủ cấp thì gửi phát hành hóa đơn điện tử (ADR 0049), phát hành xong mới phát SAL-INV và sang POSTED';

create table sal.invoice_line (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    invoice_id          uuid          not null,
    line_no             integer       not null check (line_no > 0),
    delivery_line_id    uuid          not null,
    sales_order_line_id uuid          not null,      -- dòng đơn bán của dòng giao hàng: đơn giá, chiết khấu, loại thuế
    item_id             uuid          not null,      -- id của md.item
    quantity            numeric(19,4) not null check (quantity > 0),       -- đơn vị cơ sở
    unit_price          numeric(19,4) not null check (unit_price >= 0),    -- VND trước thuế, sau chiết khấu, theo đơn vị cơ sở
    amount              numeric(19,0) not null check (amount >= 0),
    vat_category        text          not null check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED')),
    vat_rate            numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100),
    vat_amount          numeric(19,0) not null check (vat_amount >= 0),
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint invoice_line_tenant_id_uq unique (tenant_id, id),
    constraint invoice_line_invoice_fk foreign key (tenant_id, invoice_id) references sal.invoice (tenant_id, id),
    constraint invoice_line_delivery_fk foreign key (tenant_id, delivery_line_id) references sal.delivery_line (tenant_id, id),
    constraint invoice_line_order_line_fk foreign key (tenant_id, sales_order_line_id) references sal.sales_order_line (tenant_id, id)
);

create unique index invoice_line_no_uq on sal.invoice_line (tenant_id, invoice_id, line_no);
create index invoice_line_delivery_idx on sal.invoice_line (tenant_id, delivery_line_id);
create index invoice_line_order_line_idx on sal.invoice_line (tenant_id, sales_order_line_id);

alter table sal.invoice_line enable row level security;
alter table sal.invoice_line force row level security;
create policy invoice_line_tenant_isolation on sal.invoice_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger invoice_line_forbid_change_when_header_posted
    before insert or update or delete on sal.invoice_line
    for each row execute function plt.forbid_line_change_when_header_posted('sal.invoice', 'invoice_id');

comment on table sal.invoice_line is 'Dòng hóa đơn bán: một dòng giao hàng, số lượng theo đơn vị cơ sở, đơn giá và thành tiền sau chiết khấu theo đơn bán, thuế suất tra ở ngày hóa đơn';

-- ---------------------------------------------------------------- sal.einvoice_document

create table sal.einvoice_document (
    id           uuid         primary key,
    tenant_id    uuid         not null,
    invoice_id   uuid         not null,
    content      bytea        not null,               -- XML hóa đơn điện tử đúng từng byte nhà cung cấp trả
    sha256       char(64)     not null check (sha256 ~ '^[0-9a-f]{64}$'),
    created_at   timestamptz  not null,
    constraint einvoice_document_invoice_fk foreign key (tenant_id, invoice_id) references sal.invoice (tenant_id, id)
);

-- Một hóa đơn một tệp (quan hệ một – một, không phải bảng dòng của hóa đơn).
create unique index einvoice_document_invoice_uq on sal.einvoice_document (tenant_id, invoice_id);

alter table sal.einvoice_document enable row level security;
alter table sal.einvoice_document force row level security;
create policy einvoice_document_tenant_isolation on sal.einvoice_document
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete, truncate on sal.einvoice_document from mep_app;
create trigger einvoice_document_append_only before update or delete on sal.einvoice_document
    for each row execute function plt.append_only();
create trigger einvoice_document_forbid_truncate before truncate on sal.einvoice_document
    for each statement execute function plt.append_only();

comment on table sal.einvoice_document is 'XML hóa đơn điện tử đã phát hành (mục 12.2, ADR 0049), chỉ thêm dòng: không sửa, không xóa; kho lưu trữ chống ghi đè làm trước triển khai thật';
