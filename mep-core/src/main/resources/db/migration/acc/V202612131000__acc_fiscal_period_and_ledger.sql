-- Kỳ kế toán và sổ cái chỉ thêm (ADR 0032) — module accounting, schema acc.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- acc.fiscal_period: mỗi dòng một tháng dương lịch, năm tài chính trùng năm dương lịch; mở năm tạo đủ 12 kỳ; không xóa.
-- acc.journal_entry, acc.journal_line: sổ cái, CHỈ THÊM (không sửa, không xóa; sai thì bút toán đảo). Mọi nguồn (phiếu kế toán,
-- sự kiện, số dư đầu kỳ, kết chuyển) ghi vào đây qua GeneralLedger.post; database là lớp chặn cuối: kỳ phải đang mở (MEP07) và
-- bút toán phải cân, đủ hai dòng (MEP06, kiểm lúc commit).

-- ---------------------------------------------------------------- acc.fiscal_period

create table acc.fiscal_period (
    id            uuid        primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id     uuid        not null,
    fiscal_year   integer     not null,          -- năm tài chính = năm dương lịch (ADR 0032)
    period_no     integer     not null,          -- tháng 1–12
    start_date    date        not null,
    end_date      date        not null,
    status        text        not null,          -- OPEN | CLOSED
    closed_at     timestamptz,                   -- lần khóa gần nhất; null khi chưa khóa lần nào
    closed_by     uuid,
    reopen_reason text,                          -- lý do mở lại gần nhất (bắt buộc khi mở lại, mục 10.4); lịch sử ở plt.audit_log
    version       bigint      not null,
    created_at    timestamptz not null,
    created_by    uuid        not null,
    updated_at    timestamptz not null,
    updated_by    uuid        not null,
    constraint fiscal_period_status_ck check (status in ('OPEN', 'CLOSED')),
    constraint fiscal_period_year_ck check (fiscal_year between 2000 and 2999),
    constraint fiscal_period_no_ck check (period_no between 1 and 12),
    constraint fiscal_period_dates_ck check (
        start_date = make_date(fiscal_year, period_no, 1)
        and end_date = (make_date(fiscal_year, period_no, 1) + interval '1 month' - interval '1 day')::date),
    constraint fiscal_period_closed_ck check (status = 'OPEN' or (closed_at is not null and closed_by is not null)),
    constraint fiscal_period_tenant_id_uq unique (tenant_id, id)
);

create unique index fiscal_period_year_no_uq on acc.fiscal_period (tenant_id, fiscal_year, period_no);
create index fiscal_period_start_idx on acc.fiscal_period (tenant_id, start_date);

comment on table acc.fiscal_period is 'Kỳ kế toán của tenant: mỗi dòng một tháng dương lịch (năm tài chính = năm dương lịch); OPEN thì ghi sổ được, CLOSED thì không; khóa theo thứ tự, mở lại ngược thứ tự và phải có lý do; không xóa (ADR 0032)';
comment on column acc.fiscal_period.status is 'OPEN: ghi sổ được vào ngày trong kỳ; CLOSED: đã khóa, không ghi sổ được';
comment on column acc.fiscal_period.reopen_reason is 'Lý do của lần mở lại gần nhất; mọi lần mở lại có ở nhật ký thay đổi';

alter table acc.fiscal_period enable row level security;
alter table acc.fiscal_period force row level security;
create policy fiscal_period_tenant_isolation on acc.fiscal_period
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete, truncate on acc.fiscal_period from mep_app;

-- ---------------------------------------------------------------- acc.journal_entry

create table acc.journal_entry (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    org_unit_id      uuid          not null,          -- pháp nhân/chi nhánh của chứng từ nguồn; id của md.org_unit, không khóa ngoại
    entry_date       date          not null,          -- ngày hạch toán = ngày chứng từ nguồn; quyết định kỳ
    fiscal_period_id uuid          not null,
    source_type      text          not null,          -- MANUAL | EVENT | OPENING | CLOSING
    source_doc_type  varchar(30)   not null,          -- loại chứng từ nguồn (JOURNAL_VOUCHER, SALES_INVOICE…)
    source_doc_id    uuid          not null,          -- id chứng từ nguồn (có thể ở schema khác, không khóa ngoại)
    source_doc_no    varchar(30),                     -- số chứng từ nguồn
    source_event_id  uuid,                            -- id plt.outbox_event khi source_type = EVENT; một sự kiện một bút toán
    reversal_of_id   uuid,                            -- bút toán bị đảo, nếu đây là bút toán đảo; mỗi bút toán đảo được một lần
    description      text          not null,
    total_amount     numeric(19,0) not null,          -- tổng Nợ = tổng Có (VND)
    retention_until  date          not null,          -- 31/12 năm của entry_date + 10 năm (R10, mục 12)
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    constraint journal_entry_source_type_ck check (source_type in ('MANUAL', 'EVENT', 'OPENING', 'CLOSING')),
    constraint journal_entry_event_ck check (source_type <> 'EVENT' or source_event_id is not null),
    constraint journal_entry_total_ck check (total_amount > 0),
    constraint journal_entry_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint journal_entry_tenant_id_uq unique (tenant_id, id),
    constraint journal_entry_period_fk foreign key (tenant_id, fiscal_period_id) references acc.fiscal_period (tenant_id, id),
    constraint journal_entry_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.journal_entry (tenant_id, id)
);

create index journal_entry_period_idx on acc.journal_entry (tenant_id, fiscal_period_id);
create index journal_entry_date_idx on acc.journal_entry (tenant_id, entry_date);
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn đảo hai lần (null không trùng nhau trong index duy nhất).
create unique index journal_entry_reversal_uq on acc.journal_entry (tenant_id, reversal_of_id);
create unique index journal_entry_source_event_uq on acc.journal_entry (tenant_id, source_event_id);
create unique index journal_entry_manual_source_uq on acc.journal_entry (tenant_id, source_doc_type, source_doc_id)
    where source_type = 'MANUAL';

comment on table acc.journal_entry is 'Sổ cái: đầu bút toán, chỉ thêm (không sửa, không xóa; sai thì bút toán đảo). Mọi nguồn ghi qua GeneralLedger.post; kỳ phải đang mở và bút toán phải cân (ADR 0032)';
comment on column acc.journal_entry.source_event_id is 'Sự kiện outbox sinh ra bút toán (bộ hạch toán, ADR 0003); duy nhất trong tenant nên chạy lại không ghi trùng';
comment on column acc.journal_entry.reversal_of_id is 'Bút toán bị đảo; duy nhất nên mỗi bút toán chỉ đảo được một lần';

alter table acc.journal_entry enable row level security;
alter table acc.journal_entry force row level security;
create policy journal_entry_tenant_isolation on acc.journal_entry
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on acc.journal_entry from mep_app;
create trigger journal_entry_append_only before update or delete on acc.journal_entry
    for each row execute function plt.append_only();
create trigger journal_entry_forbid_truncate before truncate on acc.journal_entry
    for each statement execute function plt.append_only();

-- ---------------------------------------------------------------- acc.journal_line

create table acc.journal_line (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    journal_entry_id uuid          not null,
    line_no          integer       not null,
    account_code     varchar(20)   not null,          -- số hiệu hạch toán được: lá của acc.system_account hoặc acc.account không có con
    system_code      varchar(10)   not null,          -- tài khoản cấp 1 của danh mục chứa account_code (gom báo cáo)
    debit            numeric(19,0) not null,
    credit           numeric(19,0) not null,
    description      text,
    partner_type     text,                            -- CUSTOMER | SUPPLIER: đối tượng công nợ
    partner_id       uuid,                            -- id của md.customer hoặc md.supplier, không khóa ngoại
    org_unit_id      uuid,                            -- đơn vị chịu chi phí; id của md.org_unit, không khóa ngoại
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    constraint journal_line_side_ck check (
        debit >= 0 and credit >= 0 and ((debit > 0 and credit = 0) or (credit > 0 and debit = 0))),
    constraint journal_line_account_ck check (starts_with(account_code, system_code)),
    constraint journal_line_line_no_ck check (line_no > 0),
    constraint journal_line_partner_type_ck check (partner_type in ('CUSTOMER', 'SUPPLIER')),
    constraint journal_line_partner_ck check ((partner_type is null) = (partner_id is null)),
    constraint journal_line_entry_fk foreign key (tenant_id, journal_entry_id) references acc.journal_entry (tenant_id, id)
);

create unique index journal_line_entry_no_uq on acc.journal_line (tenant_id, journal_entry_id, line_no);
create index journal_line_account_idx on acc.journal_line (tenant_id, account_code);

comment on table acc.journal_line is 'Sổ cái: dòng bút toán, chỉ thêm; mỗi dòng đúng một bên Nợ hoặc Có dương (VND), kèm đối tượng công nợ và đơn vị chịu chi phí (ADR 0032)';
comment on column acc.journal_line.account_code is 'Số hiệu tài khoản hạch toán được tại ngày hạch toán (GeneralLedger kiểm): lá của danh mục TT99 chưa mở chi tiết, hoặc tài khoản chi tiết chưa có con';

alter table acc.journal_line enable row level security;
alter table acc.journal_line force row level security;
create policy journal_line_tenant_isolation on acc.journal_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on acc.journal_line from mep_app;
create trigger journal_line_append_only before update or delete on acc.journal_line
    for each row execute function plt.append_only();
create trigger journal_line_forbid_truncate before truncate on acc.journal_line
    for each statement execute function plt.append_only();

-- ---------------------------------------------------------------- lớp chặn cuối của sổ cái

-- Kỳ của bút toán phải đang mở và chứa ngày hạch toán. Đọc kỳ FOR SHARE: việc khóa kỳ (FOR UPDATE) chờ bút toán đang ghi và
-- ngược lại. SQLSTATE MEP07; service đã kiểm dưới cùng khóa nên tới đây là lỗi lập trình.
create function acc.check_journal_entry_period()
    returns trigger
    language plpgsql
as $function$
declare
    v_status text;
    v_start  date;
    v_end    date;
begin
    select p.status, p.start_date, p.end_date
      into v_status, v_start, v_end
      from acc.fiscal_period p
     where p.id = new.fiscal_period_id and p.tenant_id = new.tenant_id
       for share;
    if v_status is distinct from 'OPEN' or new.entry_date < v_start or new.entry_date > v_end then
        raise exception using
            errcode = 'MEP07',
            message = format('Bút toán %s: kỳ %s không mở hoặc không chứa ngày %s.',
                             new.id, new.fiscal_period_id, new.entry_date);
    end if;
    return new;
end;
$function$;

create trigger journal_entry_check_period before insert on acc.journal_entry
    for each row execute function acc.check_journal_entry_period();

-- Bút toán cân: ít nhất hai dòng, tổng Nợ = tổng Có = total_amount. Constraint trigger hoãn tới commit, gắn ở cả đầu và dòng
-- (tham số là cột chứa id của đầu): đầu không dòng, dòng lệch hay dòng thêm vào bút toán của transaction trước đều bị chặn.
-- SQLSTATE MEP06.
create function acc.check_journal_entry_balanced()
    returns trigger
    language plpgsql
as $function$
declare
    v_entry_id uuid;
    v_total    numeric(19,0);
    v_lines    integer;
    v_debit    numeric(19,0);
    v_credit   numeric(19,0);
begin
    v_entry_id := (to_jsonb(new) ->> tg_argv[0])::uuid;
    select e.total_amount into v_total from acc.journal_entry e where e.id = v_entry_id;
    select count(*), coalesce(sum(l.debit), 0), coalesce(sum(l.credit), 0)
      into v_lines, v_debit, v_credit
      from acc.journal_line l
     where l.journal_entry_id = v_entry_id;
    if v_total is null or v_lines < 2 or v_debit <> v_credit or v_debit <> v_total then
        raise exception using
            errcode = 'MEP06',
            message = format('Bút toán %s không cân: %s dòng, Nợ %s, Có %s, tổng %s.',
                             v_entry_id, v_lines, v_debit, v_credit, v_total);
    end if;
    return null;
end;
$function$;

create constraint trigger journal_entry_balanced after insert on acc.journal_entry
    deferrable initially deferred
    for each row execute function acc.check_journal_entry_balanced('id');
create constraint trigger journal_line_balanced after insert on acc.journal_line
    deferrable initially deferred
    for each row execute function acc.check_journal_entry_balanced('journal_entry_id');
