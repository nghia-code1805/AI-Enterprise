-- Sao kê ngân hàng và đối chiếu với phiếu thu, phiếu chi (ADR 0037) — module finance, schema fin.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- fin.bank_statement: một sao kê của ngân hàng cho một tài khoản ngân hàng của doanh nghiệp (quỹ loại BANK), nhập qua API. Sao kê là
-- dữ liệu ngân hàng giao sang, không phải chứng từ của doanh nghiệp: không vòng đời duyệt, không số chứng từ, không bút toán.
-- Đầu sao kê chỉ thêm (không sửa, không xóa).
-- fin.bank_statement_line: dòng sao kê. Dữ kiện của ngân hàng (ngày, chiều, số tiền, nội dung, số tham chiếu) không đổi; chỉ phần
-- đối chiếu (match_status, chứng từ được khớp, lý do bỏ qua) sửa được, bằng quyền sửa theo cột.

create table fin.bank_statement (
    id              uuid          primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id       uuid          not null,
    cash_account_id uuid          not null,          -- tài khoản ngân hàng của doanh nghiệp (fin.cash_account loại BANK)
    statement_no    varchar(50)   not null,          -- số hiệu sao kê do ngân hàng hoặc người nhập đặt; không phân biệt hoa thường
    period_from     date          not null,
    period_to       date          not null,
    opening_balance numeric(19,0) not null,          -- số dư đầu kỳ theo ngân hàng (VND, có thể âm khi thấu chi)
    closing_balance numeric(19,0) not null,          -- số dư cuối kỳ theo ngân hàng; = đầu kỳ + tiền vào − tiền ra (kiểm lúc nhập)
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint bank_statement_period_ck check (period_from <= period_to),
    constraint bank_statement_tenant_id_uq unique (tenant_id, id),
    constraint bank_statement_cash_account_fk foreign key (tenant_id, cash_account_id) references fin.cash_account (tenant_id, id)
);

create unique index bank_statement_no_uq on fin.bank_statement (tenant_id, cash_account_id, lower(statement_no));
create index bank_statement_period_idx on fin.bank_statement (tenant_id, cash_account_id, period_from);

alter table fin.bank_statement enable row level security;
alter table fin.bank_statement force row level security;
create policy bank_statement_tenant_isolation on fin.bank_statement
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on fin.bank_statement from mep_app;
create trigger bank_statement_append_only before update or delete on fin.bank_statement
    for each row execute function plt.append_only();
create trigger bank_statement_append_only_truncate before truncate on fin.bank_statement
    for each statement execute function plt.append_only();

comment on table fin.bank_statement is 'Sao kê ngân hàng của một tài khoản ngân hàng của doanh nghiệp (ADR 0037); dữ liệu ngân hàng giao sang, chỉ thêm, không phải chứng từ';
comment on column fin.bank_statement.closing_balance is 'Số dư cuối kỳ theo ngân hàng; lúc nhập phải bằng số dư đầu kỳ + tổng tiền vào − tổng tiền ra của các dòng';

create table fin.bank_statement_line (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    statement_id     uuid          not null,
    line_no          integer       not null,
    tx_date          date          not null,          -- ngày giao dịch theo ngân hàng
    direction        text          not null check (direction in ('IN', 'OUT')),   -- IN: tiền vào tài khoản; OUT: tiền ra
    amount           numeric(19,0) not null check (amount > 0),
    description      varchar(1000) not null,          -- nội dung giao dịch theo ngân hàng
    bank_ref         varchar(100),                    -- số tham chiếu giao dịch của ngân hàng (chống nhập trùng sao kê chồng nhau)
    match_status     text          not null check (match_status in ('UNMATCHED', 'MATCHED', 'IGNORED')),
    matched_doc_type text          check (matched_doc_type in ('RECEIPT', 'PAYMENT')),
    matched_doc_id   uuid,                            -- id phiếu thu hoặc phiếu chi được khớp; cùng schema nhưng khớp lỏng, kiểm ở service
    matched_at       timestamptz,
    matched_by       uuid,
    ignore_reason    varchar(500),
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint bank_statement_line_no_ck check (line_no > 0),
    constraint bank_statement_line_match_ck check (
        (match_status = 'MATCHED' and matched_doc_type is not null and matched_doc_id is not null
            and matched_at is not null and matched_by is not null and ignore_reason is null)
        or (match_status = 'IGNORED' and matched_doc_type is null and matched_doc_id is null
            and matched_at is not null and matched_by is not null and ignore_reason is not null)
        or (match_status = 'UNMATCHED' and matched_doc_type is null and matched_doc_id is null
            and matched_at is null and matched_by is null and ignore_reason is null)),
    constraint bank_statement_line_statement_fk foreign key (tenant_id, statement_id) references fin.bank_statement (tenant_id, id)
);

create unique index bank_statement_line_no_uq on fin.bank_statement_line (tenant_id, statement_id, line_no);
-- Mỗi phiếu thu, phiếu chi được khớp với nhiều nhất một dòng sao kê (khớp một–một).
create unique index bank_statement_line_doc_uq on fin.bank_statement_line (tenant_id, matched_doc_type, matched_doc_id)
    where matched_doc_id is not null;
create index bank_statement_line_ref_idx on fin.bank_statement_line (tenant_id, bank_ref) where bank_ref is not null;

alter table fin.bank_statement_line enable row level security;
alter table fin.bank_statement_line force row level security;
create policy bank_statement_line_tenant_isolation on fin.bank_statement_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Dữ kiện ngân hàng không sửa, không xóa: chỉ cột đối chiếu (và cột chung của khóa lạc quan) cấp quyền sửa.
revoke update, delete on fin.bank_statement_line from mep_app;
grant update (match_status, matched_doc_type, matched_doc_id, matched_at, matched_by, ignore_reason, version, updated_at, updated_by)
    on fin.bank_statement_line to mep_app;

comment on table fin.bank_statement_line is 'Dòng sao kê ngân hàng; dữ kiện của ngân hàng không đổi, chỉ phần đối chiếu với phiếu thu, phiếu chi sửa được (ADR 0037)';
comment on column fin.bank_statement_line.direction is 'IN: tiền vào tài khoản (khớp phiếu thu); OUT: tiền ra (khớp phiếu chi)';
comment on column fin.bank_statement_line.matched_doc_id is 'Phiếu thu hoặc phiếu chi được khớp một–một; không khóa ngoại vì hai bảng khác nhau, service kiểm quỹ, số tiền và chiều';
