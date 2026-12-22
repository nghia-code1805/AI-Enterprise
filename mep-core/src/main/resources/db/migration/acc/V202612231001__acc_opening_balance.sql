-- Số dư đầu kỳ (ADR 0045, mục 11.2): chứng từ OPENING_BALANCE số SDDK-…, mỗi tenant một chứng từ. Còn nháp thì nạp tệp từng phần
-- (bốn bảng dòng) và đối chiếu; duyệt đủ cấp thì ghi một bút toán OPENING ngày chuyển đổi, sinh khoản công nợ mở theo từng hóa
-- đơn, tạo thẻ TSCĐ và thẻ 242. Hủy để làm lại là xóa bản nháp (MEP01 cho phép); đã ghi sổ thì chỉ điều chỉnh bằng phiếu kế toán.

create table acc.opening_balance (
    id               uuid        primary key,
    tenant_id        uuid        not null,
    org_unit_id      uuid        not null,          -- pháp nhân của bút toán đầu kỳ; id của md.org_unit, không khóa ngoại
    doc_date         date        not null,          -- ngày chuyển đổi: ngày đầu một tháng; số dư là số cuối ngày hôm trước của hệ thống cũ
    doc_no           varchar(30),                   -- SDDK-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status           text        not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                          -- không dùng: số dư đầu kỳ không có phiếu đảo; giữ cột theo khung chứng từ
    retention_class  varchar(4)  not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,
    content_hash     char(64),
    description      text        not null,
    version          bigint      not null,
    created_at       timestamptz not null,
    created_by       uuid        not null,
    updated_at       timestamptz not null,
    updated_by       uuid        not null,
    constraint opening_balance_date_ck check (doc_date = date_trunc('month', doc_date)::date),
    constraint opening_balance_no_reversal_ck check (reversal_of_id is null),
    constraint opening_balance_tenant_id_uq unique (tenant_id, id)
);

-- Mỗi tenant đúng một chứng từ số dư đầu kỳ (mọi trạng thái); làm lại thì xóa bản nháp rồi lập mới.
create unique index opening_balance_tenant_uq on acc.opening_balance (tenant_id);
create unique index opening_balance_doc_no_uq on acc.opening_balance (tenant_id, doc_no) where doc_no is not null;

alter table acc.opening_balance enable row level security;
alter table acc.opening_balance force row level security;
create policy opening_balance_tenant_isolation on acc.opening_balance
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger opening_balance_forbid_delete before delete on acc.opening_balance
    for each row execute function plt.forbid_delete_unless_draft();
create trigger opening_balance_forbid_change_when_posted before update on acc.opening_balance
    for each row execute function plt.forbid_change_when_posted();
create trigger opening_balance_forbid_status_regression before update on acc.opening_balance
    for each row execute function plt.forbid_status_regression();

comment on table acc.opening_balance is 'Chứng từ số dư đầu kỳ: mỗi tenant một chứng từ; duyệt đủ cấp thì ghi bút toán OPENING ngày chuyển đổi, sinh công nợ mở, thẻ TSCĐ, thẻ 242 (ADR 0045)';
comment on column acc.opening_balance.doc_date is 'Ngày chuyển đổi (ngày đầu tháng): sổ cái của tenant bắt đầu từ ngày này, không ghi bút toán trước nó';

-- Số dư tài khoản loại 1–4 (mục 11.2 bước 2). Dòng 131/331 là tổng; chi tiết theo hóa đơn ở opening_balance_open_item_line.
create table acc.opening_balance_account_line (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    opening_balance_id uuid          not null,
    line_no            integer       not null,
    account_code       varchar(20)   not null,
    debit              numeric(19,0) not null,
    credit             numeric(19,0) not null,
    description        text,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint opening_balance_account_line_side_ck check (
        debit >= 0 and credit >= 0 and ((debit > 0 and credit = 0) or (credit > 0 and debit = 0))),
    constraint opening_balance_account_line_line_no_ck check (line_no > 0),
    constraint opening_balance_account_line_header_fk
        foreign key (tenant_id, opening_balance_id) references acc.opening_balance (tenant_id, id)
);

create unique index opening_balance_account_line_no_uq on acc.opening_balance_account_line (tenant_id, opening_balance_id, line_no);
-- Mỗi tài khoản một dòng (một bên), để đối chiếu theo tài khoản không phải cộng nhiều dòng.
create unique index opening_balance_account_line_account_uq
    on acc.opening_balance_account_line (tenant_id, opening_balance_id, lower(account_code));

alter table acc.opening_balance_account_line enable row level security;
alter table acc.opening_balance_account_line force row level security;
create policy opening_balance_account_line_tenant_isolation on acc.opening_balance_account_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger opening_balance_account_line_forbid_change_when_header_posted
    before insert or update or delete on acc.opening_balance_account_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.opening_balance', 'opening_balance_id');

comment on table acc.opening_balance_account_line is 'Dòng số dư tài khoản loại 1–4 của chứng từ số dư đầu kỳ: mỗi tài khoản một dòng, một bên (ADR 0045)';

-- Công nợ đầu kỳ theo từng hóa đơn còn mở (mục 11.2): mỗi dòng thành một khoản acc.open_item mang số, ngày, hạn của hóa đơn.
create table acc.opening_balance_open_item_line (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    opening_balance_id uuid          not null,
    line_no            integer       not null,
    account_code       varchar(20)   not null,          -- tài khoản 131… hoặc 331…; phải có dòng số dư cùng số hiệu
    partner_type       text          not null,          -- CUSTOMER (131) | SUPPLIER (331)
    partner_id         uuid          not null,          -- id của md.customer hoặc md.supplier, không khóa ngoại
    invoice_no         varchar(30)   not null,     -- cùng độ dài với acc.open_item.source_doc_no (khoản mở mang số này)
    invoice_date       date          not null,          -- trước ngày chuyển đổi
    due_date           date,
    debit              numeric(19,0) not null,
    credit             numeric(19,0) not null,
    description        text,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint opening_balance_open_item_line_side_ck check (
        debit >= 0 and credit >= 0 and ((debit > 0 and credit = 0) or (credit > 0 and debit = 0))),
    constraint opening_balance_open_item_line_line_no_ck check (line_no > 0),
    constraint opening_balance_open_item_line_partner_type_ck check (partner_type in ('CUSTOMER', 'SUPPLIER')),
    constraint opening_balance_open_item_line_due_ck check (due_date is null or due_date >= invoice_date),
    constraint opening_balance_open_item_line_header_fk
        foreign key (tenant_id, opening_balance_id) references acc.opening_balance (tenant_id, id)
);

create unique index opening_balance_open_item_line_no_uq on acc.opening_balance_open_item_line (tenant_id, opening_balance_id, line_no);

alter table acc.opening_balance_open_item_line enable row level security;
alter table acc.opening_balance_open_item_line force row level security;
create policy opening_balance_open_item_line_tenant_isolation on acc.opening_balance_open_item_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger opening_balance_open_item_line_forbid_change_when_header_posted
    before insert or update or delete on acc.opening_balance_open_item_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.opening_balance', 'opening_balance_id');

comment on table acc.opening_balance_open_item_line is 'Công nợ đầu kỳ theo hóa đơn còn mở: tổng theo tài khoản phải bằng dòng số dư 131/331 (ADR 0045)';

-- Thẻ TSCĐ đầu kỳ: nguyên giá, hao mòn lũy kế của hệ thống cũ, số tháng còn khấu hao.
create table acc.opening_balance_asset_line (
    id                       uuid          primary key,
    tenant_id                uuid          not null,
    opening_balance_id       uuid          not null,
    line_no                  integer       not null,
    code                     varchar(30)   not null,
    name                     varchar(200)  not null,
    org_unit_id              uuid          not null,     -- bộ phận sử dụng; id của md.org_unit, không khóa ngoại
    asset_account            varchar(20)   not null,     -- 211… hoặc 213…
    accumulated_account      varchar(20)   not null,     -- 214…
    expense_account          varchar(20)   not null,     -- 627…, 641…, 642…
    original_cost            numeric(19,0) not null,
    accumulated_depreciation numeric(19,0) not null,
    remaining_months         integer       not null,     -- 0 chỉ khi đã khấu hao hết
    in_service_date          date          not null,     -- trước ngày chuyển đổi
    version                  bigint        not null,
    created_at               timestamptz   not null,
    created_by               uuid          not null,
    updated_at               timestamptz   not null,
    updated_by               uuid          not null,
    constraint opening_balance_asset_line_cost_ck check (original_cost > 0),
    constraint opening_balance_asset_line_accumulated_ck check (
        accumulated_depreciation >= 0 and accumulated_depreciation <= original_cost),
    constraint opening_balance_asset_line_months_ck check (
        remaining_months between 0 and 1200 and (remaining_months > 0 or accumulated_depreciation = original_cost)),
    constraint opening_balance_asset_line_line_no_ck check (line_no > 0),
    constraint opening_balance_asset_line_header_fk
        foreign key (tenant_id, opening_balance_id) references acc.opening_balance (tenant_id, id)
);

create unique index opening_balance_asset_line_no_uq on acc.opening_balance_asset_line (tenant_id, opening_balance_id, line_no);
create unique index opening_balance_asset_line_code_uq on acc.opening_balance_asset_line (tenant_id, opening_balance_id, lower(code));

alter table acc.opening_balance_asset_line enable row level security;
alter table acc.opening_balance_asset_line force row level security;
create policy opening_balance_asset_line_tenant_isolation on acc.opening_balance_asset_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger opening_balance_asset_line_forbid_change_when_header_posted
    before insert or update or delete on acc.opening_balance_asset_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.opening_balance', 'opening_balance_id');

comment on table acc.opening_balance_asset_line is 'Thẻ TSCĐ đầu kỳ: tổng nguyên giá và hao mòn theo tài khoản phải bằng dòng số dư 211/213/214; duyệt thì tạo thẻ acc.fixed_asset (ADR 0045)';

-- Thẻ chi phí chờ phân bổ đầu kỳ: số còn lại chưa phân bổ và số tháng còn lại.
create table acc.opening_balance_deferred_line (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    opening_balance_id uuid          not null,
    line_no            integer       not null,
    code               varchar(30)   not null,
    name               varchar(200)  not null,
    org_unit_id        uuid          not null,           -- bộ phận chịu chi phí; id của md.org_unit, không khóa ngoại
    deferred_account   varchar(20)   not null,           -- 242…
    expense_account    varchar(20)   not null,           -- 627…, 641…, 642…
    remaining_amount   numeric(19,0) not null,
    remaining_periods  integer       not null,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint opening_balance_deferred_line_amount_ck check (remaining_amount > 0),
    constraint opening_balance_deferred_line_periods_ck check (remaining_periods between 1 and 1200),
    constraint opening_balance_deferred_line_line_no_ck check (line_no > 0),
    constraint opening_balance_deferred_line_header_fk
        foreign key (tenant_id, opening_balance_id) references acc.opening_balance (tenant_id, id)
);

create unique index opening_balance_deferred_line_no_uq on acc.opening_balance_deferred_line (tenant_id, opening_balance_id, line_no);
create unique index opening_balance_deferred_line_code_uq on acc.opening_balance_deferred_line (tenant_id, opening_balance_id, lower(code));

alter table acc.opening_balance_deferred_line enable row level security;
alter table acc.opening_balance_deferred_line force row level security;
create policy opening_balance_deferred_line_tenant_isolation on acc.opening_balance_deferred_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger opening_balance_deferred_line_forbid_change_when_header_posted
    before insert or update or delete on acc.opening_balance_deferred_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.opening_balance', 'opening_balance_id');

comment on table acc.opening_balance_deferred_line is 'Thẻ chi phí chờ phân bổ đầu kỳ: tổng số còn lại theo tài khoản phải bằng dòng số dư 242; duyệt thì tạo thẻ acc.deferred_expense (ADR 0045)';

-- Hao mòn mốc của thẻ đầu kỳ: lịch khấu hao chia đều phần nguyên giá trừ số này.
alter table acc.fixed_asset add column opening_accumulated numeric(19,0) not null default 0;
alter table acc.fixed_asset add constraint fixed_asset_opening_accumulated_ck
    check (opening_accumulated >= 0 and opening_accumulated <= accumulated_depreciation);
comment on column acc.fixed_asset.opening_accumulated is 'Hao mòn lũy kế lúc nhập số dư đầu kỳ (0 với thẻ của chứng từ ghi tăng); đảo khấu hao không xuống dưới số này (ADR 0045)';

-- Mỗi tenant tối đa một bút toán số dư đầu kỳ: ngày của nó là ngày bắt đầu sổ cái (GeneralLedger.openingDate).
create unique index journal_entry_opening_uq on acc.journal_entry (tenant_id) where source_type = 'OPENING';

comment on column acc.open_item.doc_date is
    'Ngày hạch toán của bút toán sinh khoản mở; riêng khoản mở của số dư đầu kỳ mang ngày hóa đơn gốc (trước ngày chuyển đổi, ADR 0045)';
