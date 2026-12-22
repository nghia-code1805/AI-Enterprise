-- GĐ 2 lát 2: mua hàng (thiết kế GĐ 2 mục 5, ADR 0048): cài đặt mua hàng, đề nghị mua, đơn mua, dòng phiếu nhập theo đơn mua
-- và hóa đơn mua vào (loại hàng hóa, đối chiếu 3 chiều). Đơn mua và đề nghị mua dừng ở APPROVED (không bút toán, D-15); hóa
-- đơn mua sang POSTED khi bộ hạch toán ghi PUR-INV.

-- ---------------------------------------------------------------- pur.purchasing_setting

create table pur.purchasing_setting (
    id                      uuid         primary key,
    tenant_id               uuid         not null,
    price_tolerance_percent numeric(9,4) not null check (price_tolerance_percent >= 0 and price_tolerance_percent <= 100),
    version                 bigint       not null,
    created_at              timestamptz  not null,
    created_by              uuid         not null,
    updated_at              timestamptz  not null,
    updated_by              uuid         not null
);

create unique index purchasing_setting_tenant_uq on pur.purchasing_setting (tenant_id);

alter table pur.purchasing_setting enable row level security;
alter table pur.purchasing_setting force row level security;
create policy purchasing_setting_tenant_isolation on pur.purchasing_setting
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on pur.purchasing_setting from mep_app;

comment on table pur.purchasing_setting is 'Cài đặt mua hàng của tenant, một dòng (thiếu dòng là mặc định): dung sai đơn giá hóa đơn mua so với giá tạm của phiếu nhập (%), vượt thì hóa đơn thêm một cấp duyệt';

-- ---------------------------------------------------------------- pur.requisition

create table pur.requisition (
    id               uuid         primary key,
    tenant_id        uuid         not null,
    org_unit_id      uuid         not null,          -- bộ phận đề nghị
    doc_date         date         not null,
    doc_no           varchar(30),                    -- DNM-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status           text         not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                           -- không dùng: đề nghị mua không có phiếu đảo
    retention_class  varchar(4)   not null default 'R5' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,
    content_hash     char(64),
    description      text         not null,
    version          bigint       not null,
    created_at       timestamptz  not null,
    created_by       uuid         not null,
    updated_at       timestamptz  not null,
    updated_by       uuid         not null,
    constraint requisition_no_reversal_ck check (reversal_of_id is null),
    constraint requisition_tenant_id_uq unique (tenant_id, id)
);

create unique index requisition_doc_no_uq on pur.requisition (tenant_id, doc_no) where doc_no is not null;
create index requisition_date_idx on pur.requisition (tenant_id, doc_date);

alter table pur.requisition enable row level security;
alter table pur.requisition force row level security;
create policy requisition_tenant_isolation on pur.requisition
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger requisition_forbid_delete before delete on pur.requisition
    for each row execute function plt.forbid_delete_unless_draft();
create trigger requisition_forbid_change_when_posted before update on pur.requisition
    for each row execute function plt.forbid_change_when_posted();
create trigger requisition_forbid_status_regression before update on pur.requisition
    for each row execute function plt.forbid_status_regression();

comment on table pur.requisition is 'Đề nghị mua REQUISITION (DNM): bộ phận đề nghị mặt hàng, số lượng, ngày cần; duyệt theo luồng của loại; chuyển thành đơn mua nháp';

create table pur.requisition_line (
    id             uuid          primary key,
    tenant_id      uuid          not null,
    requisition_id uuid          not null,
    line_no        integer       not null check (line_no > 0),
    item_id        uuid          not null,           -- id của md.item
    uom_id         uuid          not null,           -- id của md.uom
    quantity       numeric(19,4) not null check (quantity > 0),
    need_date      date,
    note           text,
    version        bigint        not null,
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    updated_at     timestamptz   not null,
    updated_by     uuid          not null,
    constraint requisition_line_tenant_id_uq unique (tenant_id, id),
    constraint requisition_line_requisition_fk foreign key (tenant_id, requisition_id) references pur.requisition (tenant_id, id)
);

create unique index requisition_line_no_uq on pur.requisition_line (tenant_id, requisition_id, line_no);

alter table pur.requisition_line enable row level security;
alter table pur.requisition_line force row level security;
create policy requisition_line_tenant_isolation on pur.requisition_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger requisition_line_forbid_change_when_header_posted
    before insert or update or delete on pur.requisition_line
    for each row execute function plt.forbid_line_change_when_header_posted('pur.requisition', 'requisition_id');

comment on table pur.requisition_line is 'Dòng đề nghị mua: mặt hàng, đơn vị tính, số lượng, ngày cần';

-- ---------------------------------------------------------------- pur.purchase_order

create table pur.purchase_order (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    org_unit_id      uuid          not null,         -- đơn vị mua hàng
    doc_date         date          not null,
    doc_no           varchar(30),                    -- DMH-<năm>-<6 chữ số>, cấp khi duyệt
    status           text          not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                           -- không dùng: đơn mua đóng phần còn lại bằng close
    retention_class  varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,
    content_hash     char(64),
    supplier_id      uuid          not null,         -- id của md.supplier
    warehouse_id     uuid          not null,         -- id của md.warehouse: kho nhận hàng
    requisition_id   uuid,                           -- đề nghị mua đã chuyển thành đơn này
    description      text          not null,
    amount           numeric(19,0) not null check (amount >= 0),     -- tổng trước thuế (sau chiết khấu)
    vat_amount       numeric(19,0) not null check (vat_amount >= 0),
    total_amount     numeric(19,0) not null check (total_amount >= 0), -- tổng sau thuế: chọn luồng duyệt
    closed_at        timestamptz,                    -- đóng phần còn lại (D-15)
    closed_by        uuid,
    close_reason     text,
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint purchase_order_no_reversal_ck check (reversal_of_id is null),
    constraint purchase_order_total_ck check (total_amount = amount + vat_amount),
    constraint purchase_order_closed_ck check ((closed_at is null) = (closed_by is null)),
    constraint purchase_order_tenant_id_uq unique (tenant_id, id),
    constraint purchase_order_requisition_fk foreign key (tenant_id, requisition_id) references pur.requisition (tenant_id, id)
);

create unique index purchase_order_doc_no_uq on pur.purchase_order (tenant_id, doc_no) where doc_no is not null;
-- Một đề nghị một đơn mua. Chỉ mục duy nhất đầy đủ (NULL vẫn lặp được): khóa ngoại sang đề nghị là quan hệ một – một, không
-- phải bảng dòng (SchemaLintIT, DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER).
create unique index purchase_order_requisition_uq on pur.purchase_order (tenant_id, requisition_id);
create index purchase_order_date_idx on pur.purchase_order (tenant_id, doc_date);
create index purchase_order_supplier_idx on pur.purchase_order (tenant_id, supplier_id);
create index purchase_order_warehouse_idx on pur.purchase_order (tenant_id, warehouse_id);

alter table pur.purchase_order enable row level security;
alter table pur.purchase_order force row level security;
create policy purchase_order_tenant_isolation on pur.purchase_order
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger purchase_order_forbid_delete before delete on pur.purchase_order
    for each row execute function plt.forbid_delete_unless_draft();
create trigger purchase_order_forbid_change_when_posted before update on pur.purchase_order
    for each row execute function plt.forbid_change_when_posted();
create trigger purchase_order_forbid_status_regression before update on pur.purchase_order
    for each row execute function plt.forbid_status_regression();

comment on table pur.purchase_order is 'Đơn mua PURCHASE_ORDER (DMH): nhà cung cấp, kho nhận, dòng hàng; duyệt theo tổng sau thuế (M-3); dừng ở APPROVED, phiếu nhập kho lập từ đơn, phần còn lại đóng bằng close (D-15)';

create table pur.purchase_order_line (
    id                uuid          primary key,
    tenant_id         uuid          not null,
    purchase_order_id uuid          not null,
    line_no           integer       not null check (line_no > 0),
    item_id           uuid          not null,        -- id của md.item
    uom_id            uuid          not null,        -- id của md.uom
    quantity          numeric(19,4) not null check (quantity > 0),
    base_quantity     numeric(19,4) not null check (base_quantity > 0),
    unit_price        numeric(19,4) not null check (unit_price >= 0), -- VND trước thuế theo đơn vị của dòng
    discount_amount   numeric(19,0) not null check (discount_amount >= 0),
    amount            numeric(19,0) not null check (amount >= 0),     -- thành tiền sau chiết khấu, trước thuế
    vat_category      text          not null check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED')),
    vat_rate          numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100),
    vat_amount        numeric(19,0) not null check (vat_amount >= 0),
    received_quantity numeric(19,4) not null check (received_quantity >= 0), -- đơn vị cơ sở, đã nhận vào kho
    rejected_quantity numeric(19,4) not null check (rejected_quantity >= 0), -- đơn vị cơ sở, không đạt kiểm tra đầu vào
    version           bigint        not null,
    created_at        timestamptz   not null,
    created_by        uuid          not null,
    updated_at        timestamptz   not null,
    updated_by        uuid          not null,
    constraint purchase_order_line_remaining_ck check (received_quantity + rejected_quantity <= base_quantity),
    constraint purchase_order_line_tenant_id_uq unique (tenant_id, id),
    constraint purchase_order_line_order_id_uq unique (tenant_id, purchase_order_id, id),
    constraint purchase_order_line_order_fk foreign key (tenant_id, purchase_order_id) references pur.purchase_order (tenant_id, id)
);

create unique index purchase_order_line_no_uq on pur.purchase_order_line (tenant_id, purchase_order_id, line_no);
create index purchase_order_line_item_idx on pur.purchase_order_line (tenant_id, item_id);

alter table pur.purchase_order_line enable row level security;
alter table pur.purchase_order_line force row level security;
create policy purchase_order_line_tenant_isolation on pur.purchase_order_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger purchase_order_line_forbid_change_when_header_posted
    before insert or update or delete on pur.purchase_order_line
    for each row execute function plt.forbid_line_change_when_header_posted('pur.purchase_order', 'purchase_order_id');

comment on table pur.purchase_order_line is 'Dòng đơn mua: mặt hàng, số lượng (và quy đổi cơ sở), đơn giá trước thuế, chiết khấu, thuế suất chép lúc lưu; số đã nhận và số không đạt (đơn vị cơ sở) cộng khi phiếu nhập ghi sổ';

-- ---------------------------------------------------------------- pur.receipt_line

create table pur.receipt_line (
    id                     uuid          primary key,
    tenant_id              uuid          not null,
    purchase_order_id      uuid          not null,   -- id của pur.purchase_order (qua khóa ngoại ghép của dòng đơn)
    purchase_order_line_id uuid          not null,
    stock_move_id          uuid          not null,   -- id của inv.stock_move (phiếu nhập)
    stock_move_line_id     uuid          not null,   -- id của inv.stock_move_line
    item_id                uuid          not null,   -- id của md.item
    warehouse_id           uuid          not null,   -- id của md.warehouse
    org_unit_id            uuid          not null,   -- đơn vị của kho nhận: đơn vị của bút toán PUR-GR
    received_on            date          not null,   -- ngày phiếu nhập
    base_quantity          numeric(19,4) not null check (base_quantity > 0),
    rejected_quantity      numeric(19,4) not null check (rejected_quantity >= 0),
    amount                 numeric(19,0) not null check (amount >= 0), -- giá tạm (VND) theo đơn giá đơn mua
    invoiced_quantity      numeric(19,4) not null check (invoiced_quantity >= 0),
    invoiced_amount        numeric(19,0) not null check (invoiced_amount >= 0), -- phần giá tạm đã đóng bằng hóa đơn
    reversed               boolean       not null,   -- phiếu nhập đã bị đảo
    version                bigint        not null,
    created_at             timestamptz   not null,
    created_by             uuid          not null,
    updated_at             timestamptz   not null,
    updated_by             uuid          not null,
    constraint receipt_line_invoiced_ck check (invoiced_quantity <= base_quantity and invoiced_amount <= amount),
    constraint receipt_line_reversed_ck check (not reversed or invoiced_quantity = 0),
    constraint receipt_line_tenant_id_uq unique (tenant_id, id),
    -- Khóa ngoại ghép sang dòng đơn mua giữ đơn và dòng khớp nhau. Không trỏ thẳng sang pur.purchase_order: dòng nhận hàng
    -- không phải dòng của đơn mua (nó sinh ra sau khi đơn đã duyệt), nên không gắn trigger bảo vệ dòng của đơn.
    constraint receipt_line_order_line_fk foreign key (tenant_id, purchase_order_id, purchase_order_line_id)
        references pur.purchase_order_line (tenant_id, purchase_order_id, id)
);

create unique index receipt_line_stock_move_line_uq on pur.receipt_line (tenant_id, stock_move_line_id);
create index receipt_line_order_line_idx on pur.receipt_line (tenant_id, purchase_order_id, purchase_order_line_id);
create index receipt_line_stock_move_idx on pur.receipt_line (tenant_id, stock_move_id);

alter table pur.receipt_line enable row level security;
alter table pur.receipt_line force row level security;
create policy receipt_line_tenant_isolation on pur.receipt_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on pur.receipt_line from mep_app;

comment on table pur.receipt_line is 'Dòng phiếu nhập kho theo đơn mua đã ghi sổ (ghi khi phiếu nhập ghi sổ): số đã nhận, số không đạt, giá tạm, số và giá tạm đã lập hóa đơn; chặn lập hóa đơn hai lần một dòng nhập và đảo phiếu nhập đã có hóa đơn';

-- ---------------------------------------------------------------- pur.supplier_invoice

create table pur.supplier_invoice (
    id                    uuid          primary key,
    tenant_id             uuid          not null,
    org_unit_id           uuid          not null,    -- đơn vị của hóa đơn = đơn vị của kho nhận các dòng
    doc_date              date          not null,    -- ngày hạch toán
    doc_no                varchar(30),               -- HDMV-<năm>-<6 chữ số>, cấp khi duyệt
    status                text          not null default 'DRAFT'
                          check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id        uuid,                      -- không dùng ở MVP: sai thì phiếu kế toán điều chỉnh
    retention_class       varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until       date,
    content_hash          char(64),
    kind                  text          not null check (kind in ('GOODS', 'SERVICE', 'ASSET')),
    supplier_id           uuid          not null,    -- id của md.supplier
    invoice_series        varchar(20),               -- ký hiệu hóa đơn của nhà cung cấp
    invoice_no            varchar(50)   not null,    -- số hóa đơn của nhà cung cấp
    invoice_date          date          not null,
    due_date              date          not null,    -- ngày hóa đơn + số ngày được nợ của nhà cung cấp
    description           text          not null,
    price_variance        boolean       not null,    -- lệch giá vượt dung sai: thêm một cấp duyệt (đặt lúc trình)
    extra_approval_levels integer       not null check (extra_approval_levels in (0, 1)),
    provisional_amount    numeric(19,0) not null check (provisional_amount >= 0), -- giá tạm đóng (Nợ 3388)
    amount                numeric(19,0) not null check (amount >= 0),             -- tiền hàng trước thuế
    vat_amount            numeric(19,0) not null check (vat_amount >= 0),
    total_amount          numeric(19,0) not null check (total_amount >= 0),       -- phải trả (Có 331)
    version               bigint        not null,
    created_at            timestamptz   not null,
    created_by            uuid          not null,
    updated_at            timestamptz   not null,
    updated_by            uuid          not null,
    constraint supplier_invoice_no_reversal_ck check (reversal_of_id is null),
    constraint supplier_invoice_total_ck check (total_amount = amount + vat_amount),
    constraint supplier_invoice_tenant_id_uq unique (tenant_id, id)
);

create unique index supplier_invoice_doc_no_uq on pur.supplier_invoice (tenant_id, doc_no) where doc_no is not null;
create unique index supplier_invoice_number_uq on pur.supplier_invoice
    (tenant_id, supplier_id, lower(coalesce(invoice_series, '')), lower(invoice_no));
create index supplier_invoice_date_idx on pur.supplier_invoice (tenant_id, doc_date);

alter table pur.supplier_invoice enable row level security;
alter table pur.supplier_invoice force row level security;
create policy supplier_invoice_tenant_isolation on pur.supplier_invoice
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger supplier_invoice_forbid_delete before delete on pur.supplier_invoice
    for each row execute function plt.forbid_delete_unless_draft();
create trigger supplier_invoice_forbid_change_when_posted before update on pur.supplier_invoice
    for each row execute function plt.forbid_change_when_posted();
create trigger supplier_invoice_forbid_status_regression before update on pur.supplier_invoice
    for each row execute function plt.forbid_status_regression();

comment on table pur.supplier_invoice is 'Hóa đơn mua vào SUPPLIER_INVOICE (HDMV, ADR 0048): GOODS đối chiếu 3 chiều với dòng phiếu nhập theo đơn mua; duyệt đủ cấp thì điều chỉnh giá trị tồn và phát PUR-INV (Nợ 3388, 1331, chênh lệch / Có 331 một khoản mở); POSTED khi bộ hạch toán ghi sổ';

create table pur.supplier_invoice_line (
    id                     uuid          primary key,
    tenant_id              uuid          not null,
    supplier_invoice_id    uuid          not null,
    line_no                integer       not null check (line_no > 0),
    receipt_line_id        uuid          not null,   -- dòng nhận hàng được lập hóa đơn
    stock_move_line_id     uuid          not null,   -- id của inv.stock_move_line (chép từ dòng nhận hàng)
    purchase_order_line_id uuid          not null,
    item_id                uuid          not null,   -- id của md.item
    quantity               numeric(19,4) not null check (quantity > 0),   -- đơn vị cơ sở
    unit_price             numeric(19,4) not null check (unit_price >= 0), -- VND trước thuế theo đơn vị cơ sở
    amount                 numeric(19,0) not null check (amount >= 0),
    vat_category           text          not null check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED')),
    vat_rate               numeric(9,4)  not null check (vat_rate >= 0 and vat_rate <= 100),
    vat_amount             numeric(19,0) not null check (vat_amount >= 0),
    provisional_amount     numeric(19,0) not null check (provisional_amount >= 0), -- giá tạm của phần này
    stock_adjustment       numeric(19,0),            -- phần chênh lệch vào giá trị tồn, đặt lúc duyệt đủ cấp
    issued_adjustment      numeric(19,0),            -- phần chênh lệch của hàng đã xuất (632), đặt lúc duyệt đủ cấp
    version                bigint        not null,
    created_at             timestamptz   not null,
    created_by             uuid          not null,
    updated_at             timestamptz   not null,
    updated_by             uuid          not null,
    constraint supplier_invoice_line_adjustment_ck check ((stock_adjustment is null) = (issued_adjustment is null)),
    constraint supplier_invoice_line_tenant_id_uq unique (tenant_id, id),
    constraint supplier_invoice_line_invoice_fk foreign key (tenant_id, supplier_invoice_id)
        references pur.supplier_invoice (tenant_id, id),
    constraint supplier_invoice_line_receipt_fk foreign key (tenant_id, receipt_line_id) references pur.receipt_line (tenant_id, id)
);

create unique index supplier_invoice_line_no_uq on pur.supplier_invoice_line (tenant_id, supplier_invoice_id, line_no);
create index supplier_invoice_line_receipt_idx on pur.supplier_invoice_line (tenant_id, receipt_line_id);

alter table pur.supplier_invoice_line enable row level security;
alter table pur.supplier_invoice_line force row level security;
create policy supplier_invoice_line_tenant_isolation on pur.supplier_invoice_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger supplier_invoice_line_forbid_change_when_header_posted
    before insert or update or delete on pur.supplier_invoice_line
    for each row execute function plt.forbid_line_change_when_header_posted('pur.supplier_invoice', 'supplier_invoice_id');

comment on table pur.supplier_invoice_line is 'Dòng hóa đơn mua vào: một dòng nhận hàng, số lượng (đơn vị cơ sở) không vượt phần chưa lập hóa đơn, đơn giá hóa đơn, thuế suất chép lúc lưu, giá tạm của phần đó; chênh lệch chia phần tồn và phần đã xuất lúc duyệt đủ cấp';
