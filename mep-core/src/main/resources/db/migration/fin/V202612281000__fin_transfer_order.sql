-- Lệnh chuyển tiền (ADR 0061, GĐ 5 lát 2b): danh sách gom phiếu chi đã duyệt để nạp tệp lên trang của ngân hàng.
-- Không phải chứng từ: không duyệt lại, không bút toán. Không bảng nào ở đây giữ số tài khoản hay số tiền của từng nhân viên.

create table fin.transfer_layout (
    id                 uuid         primary key,
    tenant_id          uuid         not null,
    cash_account_id    uuid         not null,          -- mỗi quỹ ngân hàng một mẫu; chưa khai thì dùng mẫu chung
    file_format        text         not null check (file_format in ('XLSX', 'CSV')),
    column_titles      text[]       not null,          -- hai mảng song song: tiêu đề và trường của từng cột
    column_fields      text[]       not null,
    content_max_length integer      not null,
    max_rows           integer      not null,
    bank_names         text[]       not null,          -- hai mảng song song: tên ngân hàng ghi ở MEP và mã của ngân hàng chuyển
    bank_codes         text[]       not null,
    version            bigint       not null,
    created_at         timestamptz  not null,
    created_by         uuid         not null,
    updated_at         timestamptz  not null,
    updated_by         uuid         not null,
    constraint transfer_layout_cash_account_uq unique (tenant_id, cash_account_id),
    constraint transfer_layout_cash_account_fk foreign key (tenant_id, cash_account_id) references fin.cash_account (tenant_id, id),
    constraint transfer_layout_columns_ck check (
        cardinality(column_titles) = cardinality(column_fields) and cardinality(column_titles) between 1 and 20),
    constraint transfer_layout_banks_ck check (cardinality(bank_names) = cardinality(bank_codes)),
    constraint transfer_layout_limits_ck check (content_max_length between 20 and 500 and max_rows between 1 and 5000)
);

alter table fin.transfer_layout enable row level security;
alter table fin.transfer_layout force row level security;
create policy transfer_layout_tenant_isolation on fin.transfer_layout
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on fin.transfer_layout from mep_app;

comment on table fin.transfer_layout is 'Mẫu tệp chuyển tiền theo lô mà ngân hàng của một quỹ nhận';

create table fin.transfer_order (
    id              uuid         primary key,
    tenant_id       uuid         not null,
    code            varchar(30)  not null,              -- LCT-<năm>-<6 chữ số>, có trong nội dung chuyển khoản
    cash_account_id uuid         not null,
    kind            text         not null check (kind in ('SUPPLIER', 'PAYROLL')),
    order_date      date         not null,
    status          text         not null check (status in ('OPEN', 'EXPORTED', 'CANCELLED')),
    cancel_reason   varchar(500),
    version         bigint       not null,
    created_at      timestamptz  not null,
    created_by      uuid         not null,
    updated_at      timestamptz  not null,
    updated_by      uuid         not null,
    constraint transfer_order_cancel_ck check (cancel_reason is null or status = 'CANCELLED'),
    constraint transfer_order_code_uq unique (tenant_id, code),
    constraint transfer_order_tenant_id_uq unique (tenant_id, id),
    constraint transfer_order_cash_account_fk foreign key (tenant_id, cash_account_id) references fin.cash_account (tenant_id, id)
);

create index transfer_order_cash_account_idx on fin.transfer_order (tenant_id, cash_account_id, order_date);

alter table fin.transfer_order enable row level security;
alter table fin.transfer_order force row level security;
create policy transfer_order_tenant_isolation on fin.transfer_order
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on fin.transfer_order from mep_app;

comment on table fin.transfer_order is 'Lệnh chuyển tiền: danh sách phiếu chi đã duyệt của một quỹ ngân hàng, xuất ra tệp để nạp lên trang ngân hàng (ADR 0061)';

create table fin.transfer_order_line (
    id                uuid          primary key,
    tenant_id         uuid          not null,
    transfer_order_id uuid          not null,
    line_no           integer       not null check (line_no > 0),
    payment_id        uuid          not null,          -- phiếu chi đã duyệt (fin.payment); không khóa ngoại: đây không phải dòng của phiếu
                                                       -- chi, và phiếu đã duyệt thì không xóa được
    amount            numeric(19,0) not null check (amount > 0),
    status            text          not null check (status in ('ACTIVE', 'FAILED', 'CANCELLED')),
    fail_reason       varchar(500),
    version           bigint        not null,
    created_at        timestamptz   not null,
    created_by        uuid          not null,
    updated_at        timestamptz   not null,
    updated_by        uuid          not null,
    constraint transfer_order_line_fail_ck check ((status = 'FAILED') = (fail_reason is not null)),
    constraint transfer_order_line_no_uq unique (tenant_id, transfer_order_id, line_no),
    constraint transfer_order_line_order_fk foreign key (tenant_id, transfer_order_id) references fin.transfer_order (tenant_id, id)
);

-- Một phiếu chi nằm trong tối đa một lệnh còn hiệu lực: chốt chặn cuối của việc trả hai lần.
create unique index transfer_order_line_payment_uq on fin.transfer_order_line (tenant_id, payment_id)
    where status = 'ACTIVE';

alter table fin.transfer_order_line enable row level security;
alter table fin.transfer_order_line force row level security;
create policy transfer_order_line_tenant_isolation on fin.transfer_order_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on fin.transfer_order_line from mep_app;

comment on table fin.transfer_order_line is 'Phiếu chi nằm trong một lệnh chuyển tiền';
comment on column fin.transfer_order_line.status is 'FAILED: ngân hàng chưa trả phiếu này, phiếu vào được lệnh khác';

create table fin.transfer_order_export (
    id                uuid          primary key,
    tenant_id         uuid          not null,
    transfer_order_id uuid          not null,
    export_no         integer       not null check (export_no > 0),
    row_count         integer       not null check (row_count > 0),
    total             numeric(19,0) not null check (total > 0),
    file_sha256       char(64)      not null,
    version           bigint        not null,
    created_at        timestamptz   not null,
    created_by        uuid          not null,
    updated_at        timestamptz   not null,
    updated_by        uuid          not null,
    constraint transfer_order_export_no_uq unique (tenant_id, transfer_order_id, export_no),
    constraint transfer_order_export_order_fk foreign key (tenant_id, transfer_order_id) references fin.transfer_order (tenant_id, id)
);

alter table fin.transfer_order_export enable row level security;
alter table fin.transfer_order_export force row level security;
create policy transfer_order_export_tenant_isolation on fin.transfer_order_export
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on fin.transfer_order_export from mep_app;
create trigger transfer_order_export_append_only before update or delete on fin.transfer_order_export
    for each row execute function plt.append_only();
create trigger transfer_order_export_append_only_truncate before truncate on fin.transfer_order_export
    for each statement execute function plt.append_only();

comment on table fin.transfer_order_export is 'Mỗi lần xuất tệp của lệnh chuyển tiền: ai, lúc nào, bao nhiêu dòng, bao nhiêu tiền, SHA-256 của tệp; không giữ nội dung tệp';

-- Dòng sao kê khớp được cả lệnh khi ngân hàng ghi nợ một lần.
alter table fin.bank_statement_line drop constraint bank_statement_line_matched_doc_type_check;
alter table fin.bank_statement_line add constraint bank_statement_line_matched_doc_type_check
    check (matched_doc_type in ('RECEIPT', 'PAYMENT', 'TRANSFER_ORDER'));
