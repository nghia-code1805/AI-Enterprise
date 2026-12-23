-- GĐ 2 lát 3: bán hàng (thiết kế GĐ 2 mục 6.1–6.4, ADR 0047): cài đặt bán hàng, bảng giá, báo giá, đơn bán và dòng giao hàng
-- theo đơn bán. Báo giá và đơn bán dừng ở APPROVED (không bút toán, D-15); hàng đi bằng phiếu xuất kho lập từ đơn bán, bút
-- toán giá vốn SAL-DLV do bộ hạch toán ghi. Hóa đơn bán, hàng trả lại thêm ở lát sau.

-- ---------------------------------------------------------------- sal.sales_setting

create table sal.sales_setting (
    id                   uuid         primary key,
    tenant_id            uuid         not null,
    max_discount_percent numeric(9,4) not null check (max_discount_percent >= 0 and max_discount_percent <= 100),
    version              bigint       not null,
    created_at           timestamptz  not null,
    created_by           uuid         not null,
    updated_at           timestamptz  not null,
    updated_by           uuid         not null
);

create unique index sales_setting_tenant_uq on sal.sales_setting (tenant_id);

alter table sal.sales_setting enable row level security;
alter table sal.sales_setting force row level security;
create policy sales_setting_tenant_isolation on sal.sales_setting
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on sal.sales_setting from mep_app;

comment on table sal.sales_setting is 'Cài đặt bán hàng của tenant, một dòng (thiếu dòng là mặc định): chiết khấu tối đa (%) của dòng báo giá và đơn bán, vượt thì đơn bán đi luồng duyệt ngoại lệ';

-- ---------------------------------------------------------------- sal.price_list

create table sal.price_list (
    id          uuid         primary key,
    tenant_id   uuid         not null,
    code        varchar(30)  not null,
    name        varchar(200) not null,
    customer_id uuid,                                -- id của md.customer; trống là bảng giá chung
    valid_from  date         not null,
    valid_to    date,                                -- trống là không hết hạn
    status      text         not null check (status in ('ACTIVE', 'INACTIVE')),
    version     bigint       not null,
    created_at  timestamptz  not null,
    created_by  uuid         not null,
    updated_at  timestamptz  not null,
    updated_by  uuid         not null,
    constraint price_list_valid_ck check (valid_to is null or valid_to >= valid_from),
    constraint price_list_tenant_id_uq unique (tenant_id, id)
);

create unique index price_list_code_uq on sal.price_list (tenant_id, lower(code));
create index price_list_customer_idx on sal.price_list (tenant_id, customer_id);

alter table sal.price_list enable row level security;
alter table sal.price_list force row level security;
create policy price_list_tenant_isolation on sal.price_list
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on sal.price_list from mep_app;

comment on table sal.price_list is 'Bảng giá bán (D-13): chung hoặc của một khách hàng, hiệu lực từ ngày đến ngày; không phải chứng từ, ngừng dùng bằng INACTIVE';

create table sal.price_list_line (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    price_list_id uuid          not null,
    line_no       integer       not null check (line_no > 0),
    item_id       uuid          not null,            -- id của md.item
    uom_id        uuid          not null,            -- id của md.uom
    unit_price    numeric(19,4) not null check (unit_price >= 0), -- VND trước thuế theo đơn vị của dòng
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint price_list_line_tenant_id_uq unique (tenant_id, id),
    constraint price_list_line_list_fk foreign key (tenant_id, price_list_id) references sal.price_list (tenant_id, id)
);

-- Không trùng cặp mặt hàng – đơn vị trong một bảng: service kiểm trên cả bộ dòng (sửa thay cả bộ dòng theo vị trí, chỉ mục
-- duy nhất theo mặt hàng sẽ vấp lúc Hibernate thêm dòng trước khi xóa dòng cũ).
create unique index price_list_line_no_uq on sal.price_list_line (tenant_id, price_list_id, line_no);
create index price_list_line_item_idx on sal.price_list_line (tenant_id, item_id, uom_id);

alter table sal.price_list_line enable row level security;
alter table sal.price_list_line force row level security;
create policy price_list_line_tenant_isolation on sal.price_list_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table sal.price_list_line is 'Dòng bảng giá: mặt hàng, đơn vị tính, đơn giá bán trước thuế; mỗi cặp mặt hàng – đơn vị một dòng';

-- ---------------------------------------------------------------- sal.quotation

create table sal.quotation (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    org_unit_id      uuid          not null,         -- đơn vị bán hàng
    doc_date         date          not null,
    doc_no           varchar(30),                    -- BG-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status           text          not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                           -- không dùng: báo giá không có phiếu đảo
    retention_class  varchar(4)    not null default 'R5' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,
    content_hash     char(64),
    customer_id      uuid          not null,         -- id của md.customer
    valid_until      date,                           -- báo giá hết hiệu lực sau ngày này
    description      text          not null,
    amount           numeric(19,0) not null check (amount >= 0),
    vat_amount       numeric(19,0) not null check (vat_amount >= 0),
    total_amount     numeric(19,0) not null check (total_amount >= 0),
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint quotation_no_reversal_ck check (reversal_of_id is null),
    constraint quotation_total_ck check (total_amount = amount + vat_amount),
    constraint quotation_valid_ck check (valid_until is null or valid_until >= doc_date),
    constraint quotation_tenant_id_uq unique (tenant_id, id)
);

create unique index quotation_doc_no_uq on sal.quotation (tenant_id, doc_no) where doc_no is not null;
create index quotation_date_idx on sal.quotation (tenant_id, doc_date);
create index quotation_customer_idx on sal.quotation (tenant_id, customer_id);

alter table sal.quotation enable row level security;
alter table sal.quotation force row level security;
create policy quotation_tenant_isolation on sal.quotation
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger quotation_forbid_delete before delete on sal.quotation
    for each row execute function plt.forbid_delete_unless_draft();
create trigger quotation_forbid_change_when_posted before update on sal.quotation
    for each row execute function plt.forbid_change_when_posted();
create trigger quotation_forbid_status_regression before update on sal.quotation
    for each row execute function plt.forbid_status_regression();

comment on table sal.quotation is 'Báo giá QUOTATION (BG): khách hàng, dòng hàng, hiệu lực; duyệt một cấp; chuyển thành đúng một đơn bán nháp';

create table sal.quotation_line (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    quotation_id     uuid          not null,
    line_no          integer       not null check (line_no > 0),
    item_id          uuid          not null,         -- id của md.item
    uom_id           uuid          not null,         -- id của md.uom
    quantity         numeric(19,4) not null check (quantity > 0),
    base_quantity    numeric(19,4) not null check (base_quantity > 0),
    unit_price       numeric(19,4) not null check (unit_price >= 0),
    discount_percent numeric(9,4)  not null check (discount_percent >= 0 and discount_percent <= 100),
    amount           numeric(19,0) not null check (amount >= 0), -- thành tiền sau chiết khấu, trước thuế
    vat_category     text          not null check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED')),
    vat_rate         numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100),
    vat_amount       numeric(19,0) not null check (vat_amount >= 0),
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint quotation_line_tenant_id_uq unique (tenant_id, id),
    constraint quotation_line_quotation_fk foreign key (tenant_id, quotation_id) references sal.quotation (tenant_id, id)
);

create unique index quotation_line_no_uq on sal.quotation_line (tenant_id, quotation_id, line_no);

alter table sal.quotation_line enable row level security;
alter table sal.quotation_line force row level security;
create policy quotation_line_tenant_isolation on sal.quotation_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger quotation_line_forbid_change_when_header_posted
    before insert or update or delete on sal.quotation_line
    for each row execute function plt.forbid_line_change_when_header_posted('sal.quotation', 'quotation_id');

comment on table sal.quotation_line is 'Dòng báo giá: mặt hàng, số lượng (và quy đổi cơ sở), đơn giá, chiết khấu (%), thuế suất chép lúc lưu';

-- ---------------------------------------------------------------- sal.sales_order

create table sal.sales_order (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    org_unit_id      uuid          not null,         -- đơn vị bán hàng
    doc_date         date          not null,
    doc_no           varchar(30),                    -- DBH-<năm>-<6 chữ số>, cấp khi duyệt
    status           text          not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                           -- không dùng: đơn bán đóng phần còn lại bằng close
    retention_class  varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,
    content_hash     char(64),
    customer_id      uuid          not null,         -- id của md.customer
    warehouse_id     uuid          not null,         -- id của md.warehouse: kho xuất (có thể là kho hàng gửi bán)
    quotation_id     uuid,                           -- báo giá đã chuyển thành đơn này
    delivery_date    date,                           -- ngày giao dự kiến
    description      text          not null,
    amount           numeric(19,0) not null check (amount >= 0),     -- tổng trước thuế (sau chiết khấu)
    vat_amount       numeric(19,0) not null check (vat_amount >= 0),
    total_amount     numeric(19,0) not null check (total_amount >= 0), -- tổng sau thuế: chọn luồng duyệt, mức dùng hạn mức
    exception_reason text          check (exception_reason in ('CREDIT_LIMIT', 'DISCOUNT', 'CREDIT_LIMIT_AND_DISCOUNT')),
    credit_limit     numeric(19,0),                  -- hạn mức của khách hàng lúc trình
    credit_exposure  numeric(19,0),                  -- mức dùng hạn mức lúc trình, gồm cả đơn này (ADR 0047)
    closed_at        timestamptz,                    -- đóng phần còn lại (D-15)
    closed_by        uuid,
    close_reason     text,
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint sales_order_no_reversal_ck check (reversal_of_id is null),
    constraint sales_order_total_ck check (total_amount = amount + vat_amount),
    constraint sales_order_closed_ck check ((closed_at is null) = (closed_by is null)),
    constraint sales_order_credit_ck check ((credit_limit is null) = (credit_exposure is null)),
    constraint sales_order_tenant_id_uq unique (tenant_id, id),
    constraint sales_order_quotation_fk foreign key (tenant_id, quotation_id) references sal.quotation (tenant_id, id)
);

create unique index sales_order_doc_no_uq on sal.sales_order (tenant_id, doc_no) where doc_no is not null;
-- Một báo giá một đơn bán. Chỉ mục duy nhất đầy đủ (NULL vẫn lặp được): khóa ngoại sang báo giá là quan hệ một – một, không
-- phải bảng dòng (SchemaLintIT, DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER).
create unique index sales_order_quotation_uq on sal.sales_order (tenant_id, quotation_id);
create index sales_order_date_idx on sal.sales_order (tenant_id, doc_date);
create index sales_order_customer_idx on sal.sales_order (tenant_id, customer_id, status);
create index sales_order_warehouse_idx on sal.sales_order (tenant_id, warehouse_id);

alter table sal.sales_order enable row level security;
alter table sal.sales_order force row level security;
create policy sales_order_tenant_isolation on sal.sales_order
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger sales_order_forbid_delete before delete on sal.sales_order
    for each row execute function plt.forbid_delete_unless_draft();
create trigger sales_order_forbid_change_when_posted before update on sal.sales_order
    for each row execute function plt.forbid_change_when_posted();
create trigger sales_order_forbid_status_regression before update on sal.sales_order
    for each row execute function plt.forbid_status_regression();

comment on table sal.sales_order is 'Đơn bán SALES_ORDER (DBH): khách hàng, kho xuất, dòng hàng; trình kiểm hạn mức công nợ (ADR 0047) và chiết khấu, vượt thì đi luồng SALES_ORDER_EXCEPTION; duyệt đủ cấp giữ hàng; dừng ở APPROVED, phiếu xuất kho lập từ đơn, phần còn lại đóng bằng close (D-15)';

create table sal.sales_order_line (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    sales_order_id     uuid          not null,
    line_no            integer       not null check (line_no > 0),
    item_id            uuid          not null,       -- id của md.item
    uom_id             uuid          not null,       -- id của md.uom
    quantity           numeric(19,4) not null check (quantity > 0),
    base_quantity      numeric(19,4) not null check (base_quantity > 0),
    unit_price         numeric(19,4) not null check (unit_price >= 0), -- VND trước thuế theo đơn vị của dòng
    discount_percent   numeric(9,4)  not null check (discount_percent >= 0 and discount_percent <= 100),
    amount             numeric(19,0) not null check (amount >= 0),     -- thành tiền sau chiết khấu, trước thuế
    vat_category       text          not null check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED')),
    vat_rate           numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100),
    vat_amount         numeric(19,0) not null check (vat_amount >= 0),
    reserved_quantity  numeric(19,4) not null check (reserved_quantity >= 0),  -- đơn vị cơ sở, đang giữ ở kho
    delivered_quantity numeric(19,4) not null check (delivered_quantity >= 0), -- đơn vị cơ sở, đã xuất giao
    invoiced_quantity  numeric(19,4) not null check (invoiced_quantity >= 0),  -- đơn vị cơ sở, đã lập hóa đơn
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint sales_order_line_open_ck check (reserved_quantity + delivered_quantity <= base_quantity),
    constraint sales_order_line_invoiced_ck check (invoiced_quantity <= delivered_quantity),
    constraint sales_order_line_tenant_id_uq unique (tenant_id, id),
    constraint sales_order_line_order_id_uq unique (tenant_id, sales_order_id, id),
    constraint sales_order_line_order_fk foreign key (tenant_id, sales_order_id) references sal.sales_order (tenant_id, id)
);

create unique index sales_order_line_no_uq on sal.sales_order_line (tenant_id, sales_order_id, line_no);
create index sales_order_line_item_idx on sal.sales_order_line (tenant_id, item_id);

alter table sal.sales_order_line enable row level security;
alter table sal.sales_order_line force row level security;
create policy sales_order_line_tenant_isolation on sal.sales_order_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger sales_order_line_forbid_change_when_header_posted
    before insert or update or delete on sal.sales_order_line
    for each row execute function plt.forbid_line_change_when_header_posted('sal.sales_order', 'sales_order_id');

comment on table sal.sales_order_line is 'Dòng đơn bán: mặt hàng, số lượng (và quy đổi cơ sở), đơn giá, chiết khấu (%), thuế suất chép lúc lưu; số đang giữ, đã giao, đã lập hóa đơn (đơn vị cơ sở) ghi khi duyệt, giao, đóng';

-- ---------------------------------------------------------------- sal.delivery_line

create table sal.delivery_line (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    sales_order_id      uuid          not null,      -- id của sal.sales_order (qua khóa ngoại ghép của dòng đơn)
    sales_order_line_id uuid          not null,
    stock_move_id       uuid          not null,      -- id của inv.stock_move (phiếu xuất)
    stock_move_line_id  uuid          not null,      -- id của inv.stock_move_line
    item_id             uuid          not null,      -- id của md.item
    warehouse_id        uuid          not null,      -- id của md.warehouse
    org_unit_id         uuid          not null,      -- đơn vị của kho xuất: đơn vị của bút toán SAL-DLV
    delivered_on        date          not null,      -- ngày phiếu xuất
    base_quantity       numeric(19,4) not null check (base_quantity > 0),
    cost_amount         numeric(19,0) not null check (cost_amount >= 0), -- giá vốn (VND) của dòng xuất
    consignment         boolean       not null,      -- xuất từ kho hàng gửi bán (157)
    invoiced_quantity   numeric(19,4) not null check (invoiced_quantity >= 0),
    reversed            boolean       not null,      -- phiếu xuất đã bị đảo
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint delivery_line_invoiced_ck check (invoiced_quantity <= base_quantity),
    constraint delivery_line_reversed_ck check (not reversed or invoiced_quantity = 0),
    constraint delivery_line_tenant_id_uq unique (tenant_id, id),
    -- Khóa ngoại ghép sang dòng đơn bán giữ đơn và dòng khớp nhau. Không trỏ thẳng sang sal.sales_order: dòng giao hàng không
    -- phải dòng của đơn bán (nó sinh ra sau khi đơn đã duyệt), nên không gắn trigger bảo vệ dòng của đơn.
    constraint delivery_line_order_line_fk foreign key (tenant_id, sales_order_id, sales_order_line_id)
        references sal.sales_order_line (tenant_id, sales_order_id, id)
);

create unique index delivery_line_stock_move_line_uq on sal.delivery_line (tenant_id, stock_move_line_id);
create index delivery_line_order_line_idx on sal.delivery_line (tenant_id, sales_order_id, sales_order_line_id);
create index delivery_line_stock_move_idx on sal.delivery_line (tenant_id, stock_move_id);

alter table sal.delivery_line enable row level security;
alter table sal.delivery_line force row level security;
create policy delivery_line_tenant_isolation on sal.delivery_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on sal.delivery_line from mep_app;

comment on table sal.delivery_line is 'Dòng giao hàng theo đơn bán: mỗi dòng phiếu xuất kho đã ghi sổ một dòng, nhớ dòng đơn, số giao (đơn vị cơ sở), giá vốn, kho gửi bán, số đã lập hóa đơn và cờ đảo; hóa đơn bán (lát sau) lập từ đây';
