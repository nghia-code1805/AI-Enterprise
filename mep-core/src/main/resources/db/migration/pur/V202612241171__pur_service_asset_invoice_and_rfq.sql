-- GĐ 2 lát 5c (thiết kế mục 5 và 19): dòng dịch vụ và dòng tài sản của hóa đơn mua vào (PUR-SVC, FA-ACQ), yêu cầu báo giá.

-- ---------------------------------------------------------------- pur.supplier_invoice_service_line

create table pur.supplier_invoice_service_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    supplier_invoice_id  uuid          not null,
    line_no              integer       not null check (line_no > 0),
    description          varchar(500)  not null,
    expense_account      varchar(20)   not null,   -- 627…, 641…, 642…; bộ hạch toán kiểm hạch toán được
    expense_org_unit_id  uuid          not null,   -- đơn vị chịu chi phí; id của md.org_unit
    amount               numeric(19,0) not null check (amount > 0),        -- VND trước thuế
    vat_category         text          not null check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED')),
    vat_rate             numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100),
    vat_amount           numeric(19,0) not null check (vat_amount >= 0),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint supplier_invoice_service_line_account_ck check (expense_account ~ '^(627|641|642)'),
    constraint supplier_invoice_service_line_tenant_id_uq unique (tenant_id, id),
    constraint supplier_invoice_service_line_invoice_fk foreign key (tenant_id, supplier_invoice_id)
        references pur.supplier_invoice (tenant_id, id)
);

create unique index supplier_invoice_service_line_no_uq on pur.supplier_invoice_service_line (tenant_id, supplier_invoice_id, line_no);

alter table pur.supplier_invoice_service_line enable row level security;
alter table pur.supplier_invoice_service_line force row level security;
create policy supplier_invoice_service_line_tenant_isolation on pur.supplier_invoice_service_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger supplier_invoice_service_line_forbid_change_when_header_posted
    before insert or update or delete on pur.supplier_invoice_service_line
    for each row execute function plt.forbid_line_change_when_header_posted('pur.supplier_invoice', 'supplier_invoice_id');

comment on table pur.supplier_invoice_service_line is 'Dòng hóa đơn mua dịch vụ (kind = SERVICE, PUR-SVC): không qua kho, chi phí theo tài khoản và đơn vị chịu chi phí của từng dòng';

-- ---------------------------------------------------------------- pur.supplier_invoice_asset_line

create table pur.supplier_invoice_asset_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    supplier_invoice_id  uuid          not null,
    line_no              integer       not null check (line_no > 0),
    asset_name           varchar(200)  not null,
    asset_org_unit_id    uuid          not null,   -- bộ phận sử dụng; id của md.org_unit
    asset_account        varchar(20)   not null,   -- nguyên giá: 211…, 213…
    accumulated_account  varchar(20)   not null,   -- hao mòn lũy kế: 214…
    expense_account      varchar(20)   not null,   -- chi phí khấu hao: 627…, 641…, 642…
    useful_life_months   integer       not null check (useful_life_months between 1 and 1200),
    in_service_date      date          not null,
    amount               numeric(19,0) not null check (amount > 0),        -- VND trước thuế
    vat_category         text          not null check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED')),
    vat_rate             numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100),
    vat_amount           numeric(19,0) not null check (vat_amount >= 0),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint supplier_invoice_asset_line_accounts_ck check (asset_account ~ '^(211|213)' and accumulated_account ~ '^214'
        and expense_account ~ '^(627|641|642)'),
    constraint supplier_invoice_asset_line_tenant_id_uq unique (tenant_id, id),
    constraint supplier_invoice_asset_line_invoice_fk foreign key (tenant_id, supplier_invoice_id)
        references pur.supplier_invoice (tenant_id, id)
);

create unique index supplier_invoice_asset_line_no_uq on pur.supplier_invoice_asset_line (tenant_id, supplier_invoice_id, line_no);

alter table pur.supplier_invoice_asset_line enable row level security;
alter table pur.supplier_invoice_asset_line force row level security;
create policy supplier_invoice_asset_line_tenant_isolation on pur.supplier_invoice_asset_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger supplier_invoice_asset_line_forbid_change_when_header_posted
    before insert or update or delete on pur.supplier_invoice_asset_line
    for each row execute function plt.forbid_line_change_when_header_posted('pur.supplier_invoice', 'supplier_invoice_id');

comment on table pur.supplier_invoice_asset_line is 'Dòng hóa đơn mua tài sản cố định (kind = ASSET, FA-ACQ): mỗi dòng một thẻ acc.fixed_asset, bộ hạch toán tạo cùng transaction với bút toán (D-17)';

-- ---------------------------------------------------------------- pur.rfq

create table pur.rfq (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,   -- đơn vị mua hàng: đơn vị của đơn mua sinh ra
    code                 varchar(30)   not null,   -- mã do người lập đặt, không đổi
    description          text          not null,
    response_due         date,                     -- hạn nhà cung cấp trả lời
    requisition_id       uuid,                     -- đề nghị mua gốc (pur.requisition); nhiều yêu cầu báo giá cho một đề nghị được
    status               text          not null check (status in ('OPEN', 'CLOSED', 'CANCELLED')),
    selected_supplier_id uuid,                     -- nhà cung cấp được chọn khi đóng
    cancel_reason        text,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint rfq_selected_ck check ((status = 'CLOSED') = (selected_supplier_id is not null)),
    constraint rfq_cancelled_ck check ((status = 'CANCELLED') = (cancel_reason is not null)),
    constraint rfq_tenant_id_uq unique (tenant_id, id)
);

create unique index rfq_code_uq on pur.rfq (tenant_id, lower(code));
create index rfq_requisition_idx on pur.rfq (tenant_id, requisition_id);

alter table pur.rfq enable row level security;
alter table pur.rfq force row level security;
create policy rfq_tenant_isolation on pur.rfq
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on pur.rfq from mep_app;

comment on table pur.rfq is 'Yêu cầu báo giá (D-14, lưu 5 năm): không phải chứng từ, không duyệt; đóng thì chọn một nhà cung cấp và sinh đơn mua nháp theo giá đã báo';

create table pur.rfq_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    rfq_id               uuid          not null,
    line_no              integer       not null check (line_no > 0),
    item_id              uuid          not null,   -- id của md.item
    uom_id               uuid          not null,   -- id của md.uom
    quantity             numeric(19,4) not null check (quantity > 0),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint rfq_line_tenant_id_uq unique (tenant_id, id),
    constraint rfq_line_rfq_fk foreign key (tenant_id, rfq_id) references pur.rfq (tenant_id, id)
);

create unique index rfq_line_no_uq on pur.rfq_line (tenant_id, rfq_id, line_no);

alter table pur.rfq_line enable row level security;
alter table pur.rfq_line force row level security;
create policy rfq_line_tenant_isolation on pur.rfq_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table pur.rfq_line is 'Mặt hàng, đơn vị tính và số lượng hỏi giá; không đổi sau khi lập (hỏi sai thì hủy và lập mới)';

create table pur.rfq_supplier (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    rfq_id               uuid          not null,
    seq_no               integer       not null check (seq_no > 0),
    supplier_id          uuid          not null,   -- id của md.supplier
    note                 varchar(500),             -- điều kiện kèm báo giá (thời hạn giao, thanh toán)
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint rfq_supplier_tenant_id_uq unique (tenant_id, id),
    constraint rfq_supplier_rfq_fk foreign key (tenant_id, rfq_id) references pur.rfq (tenant_id, id)
);

create unique index rfq_supplier_supplier_uq on pur.rfq_supplier (tenant_id, rfq_id, supplier_id);

alter table pur.rfq_supplier enable row level security;
alter table pur.rfq_supplier force row level security;
create policy rfq_supplier_tenant_isolation on pur.rfq_supplier
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table pur.rfq_supplier is 'Nhà cung cấp được hỏi giá trong một yêu cầu báo giá';

create table pur.rfq_quote_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    rfq_supplier_id      uuid          not null,
    rfq_line_id          uuid          not null,
    unit_price           numeric(19,4) not null check (unit_price > 0), -- VND trước thuế theo đơn vị của dòng hỏi giá
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint rfq_quote_line_tenant_id_uq unique (tenant_id, id),
    constraint rfq_quote_line_supplier_fk foreign key (tenant_id, rfq_supplier_id) references pur.rfq_supplier (tenant_id, id),
    constraint rfq_quote_line_line_fk foreign key (tenant_id, rfq_line_id) references pur.rfq_line (tenant_id, id)
);

create unique index rfq_quote_line_line_uq on pur.rfq_quote_line (tenant_id, rfq_supplier_id, rfq_line_id);
create index rfq_quote_line_line_idx on pur.rfq_quote_line (tenant_id, rfq_line_id);

alter table pur.rfq_quote_line enable row level security;
alter table pur.rfq_quote_line force row level security;
create policy rfq_quote_line_tenant_isolation on pur.rfq_quote_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table pur.rfq_quote_line is 'Đơn giá một nhà cung cấp báo cho một dòng hỏi giá; không có dòng là chưa báo hoặc không cung cấp';

-- ---------------------------------------------------------------- đơn mua sinh từ yêu cầu báo giá

alter table pur.purchase_order add column rfq_id uuid;
alter table pur.purchase_order
    add constraint purchase_order_rfq_fk foreign key (tenant_id, rfq_id) references pur.rfq (tenant_id, id);
-- Một yêu cầu báo giá một đơn mua; xóa đơn nháp thì chọn lại được.
create unique index purchase_order_rfq_uq on pur.purchase_order (tenant_id, rfq_id);
comment on column pur.purchase_order.rfq_id is 'Yêu cầu báo giá đã sinh ra đơn này';
