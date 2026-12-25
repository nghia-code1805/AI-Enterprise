-- Nạp sao kê từ tệp, tự khớp và khớp nhiều dòng một phiếu (ADR 0037 mục "Cập nhật 2026-12-25", GĐ 5 lát 2a).
-- Cột mới đều cho phép trống hoặc có mặc định nên core-api cũ vẫn ghi được trong lúc cuốn chiếu, trừ một việc: bỏ khớp dòng mà bản mới
-- vừa khớp (bản cũ không xóa match_method, ràng buộc bên dưới từ chối; thử lại sau khi cuốn chiếu xong).

create table fin.statement_layout (
    id                  uuid         primary key,
    tenant_id           uuid         not null,
    cash_account_id     uuid         not null,          -- mỗi quỹ ngân hàng một mẫu
    date_column         varchar(200) not null,          -- các cột *_column là tiêu đề ghi trên tệp của ngân hàng
    description_columns text[]       not null,
    ref_column          varchar(200),
    balance_column      varchar(200),
    debit_column        varchar(200),                   -- tiền ra
    credit_column       varchar(200),                   -- tiền vào
    amount_column       varchar(200),                   -- một cột có dấu: âm là tiền ra
    date_format         text         not null check (date_format in ('DMY_SLASH', 'DMY_DASH', 'YMD_DASH')),
    thousands_separator text         not null check (thousands_separator in ('COMMA', 'DOT')),
    csv_delimiter       text         not null check (csv_delimiter in ('COMMA', 'SEMICOLON', 'TAB')),
    version             bigint       not null,
    created_at          timestamptz  not null,
    created_by          uuid         not null,
    updated_at          timestamptz  not null,
    updated_by          uuid         not null,
    constraint statement_layout_cash_account_uq unique (tenant_id, cash_account_id),
    constraint statement_layout_cash_account_fk foreign key (tenant_id, cash_account_id) references fin.cash_account (tenant_id, id),
    constraint statement_layout_description_ck check (cardinality(description_columns) between 1 and 5),
    constraint statement_layout_amount_ck check (
        (amount_column is not null and debit_column is null and credit_column is null)
        or (amount_column is null and debit_column is not null and credit_column is not null))
);

alter table fin.statement_layout enable row level security;
alter table fin.statement_layout force row level security;
create policy statement_layout_tenant_isolation on fin.statement_layout
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on fin.statement_layout from mep_app;

comment on table fin.statement_layout is 'Mẫu cột của tệp sao kê do ngân hàng của một quỹ xuất ra: tiêu đề nào là ngày, số tiền, nội dung, số tham chiếu, số dư';

alter table fin.bank_statement add column file_sha256 char(64);
create unique index bank_statement_file_uq on fin.bank_statement (tenant_id, cash_account_id, file_sha256)
    where file_sha256 is not null;
comment on column fin.bank_statement.file_sha256 is 'SHA-256 của tệp đã nạp (chống nạp lại cùng tệp); trống khi sao kê gửi qua JSON';

alter table fin.bank_statement_line
    add column match_method text check (match_method in ('AUTO', 'MANUAL')),
    add column match_shared boolean not null default false,
    add constraint bank_statement_line_method_ck check (
        match_status = 'MATCHED' or (match_method is null and not match_shared));
grant update (match_method, match_shared) on fin.bank_statement_line to mep_app;
comment on column fin.bank_statement_line.match_method is 'AUTO: hệ thống tự khớp; MANUAL: người khớp. Trống ở dòng đã khớp trước khi có cột này, coi là MANUAL';
comment on column fin.bank_statement_line.match_shared is 'true: phiếu chi lương hoặc tạm ứng, nhiều dòng sao kê cùng khớp một phiếu (tổng không vượt số tiền phiếu, kiểm ở service dưới khóa)';

-- Một phiếu một dòng, trừ phiếu cho phép nhiều dòng.
drop index fin.bank_statement_line_doc_uq;
create unique index bank_statement_line_doc_uq on fin.bank_statement_line (tenant_id, matched_doc_type, matched_doc_id)
    where matched_doc_id is not null and not match_shared;
create index bank_statement_line_doc_idx on fin.bank_statement_line (tenant_id, matched_doc_type, matched_doc_id)
    where matched_doc_id is not null;

alter table fin.receipt add column bank_ref varchar(100);
create index receipt_bank_ref_idx on fin.receipt (tenant_id, cash_account_id, lower(bank_ref)) where bank_ref is not null;
comment on column fin.receipt.bank_ref is 'Số tham chiếu giao dịch trên báo có của ngân hàng, kế toán chép khi lập phiếu; dấu hiệu tự khớp với sao kê';
