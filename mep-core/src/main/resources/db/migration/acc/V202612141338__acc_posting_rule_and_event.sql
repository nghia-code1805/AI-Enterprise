-- Bộ hạch toán theo sự kiện (ADR 0003, ADR 0033) — module accounting, schema acc.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- acc.posting_rule / posting_rule_line: quy tắc của tenant ánh xạ một mã sự kiện (SAL-INV, FIN-RCV…) sang các dòng Nợ/Có. Không có
-- ngôn ngữ biểu thức: tài khoản là số hiệu cố định hoặc đường dẫn trường của sự kiện, số tiền là đường dẫn trường (ADR 0033, mục 3).
-- acc.posting_event: hàng đợi của kế toán, mỗi sự kiện bộ hạch toán nhận được là một dòng POSTED / ERROR / IGNORED (mục 2).

create table acc.posting_rule (
    id             uuid        primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id      uuid        not null,
    event_code     varchar(20) not null check (event_code ~ '^[A-Z]{2,4}-[A-Z]{2,6}$'), -- mã sự kiện của mục 6
    effective_from date        not null,          -- áp cho sự kiện có ngày chứng từ từ ngày này
    status         text        not null check (status in ('ACTIVE', 'INACTIVE')),
    description    varchar(500) not null,
    version        bigint      not null,
    created_at     timestamptz not null,
    created_by     uuid        not null,
    updated_at     timestamptz not null,
    updated_by     uuid        not null,
    constraint posting_rule_tenant_id_uq unique (tenant_id, id),
    constraint posting_rule_event_from_uq unique (tenant_id, event_code, effective_from)
);

alter table acc.posting_rule enable row level security;
alter table acc.posting_rule force row level security;
create policy posting_rule_tenant_isolation on acc.posting_rule
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Quy tắc là cấu hình có nhật ký thay đổi: ngừng dùng bằng status, không xóa (bút toán và hàng đợi trỏ về quy tắc đã dùng).
revoke delete on acc.posting_rule from mep_app;

comment on table acc.posting_rule is 'Quy tắc hạch toán của tenant cho một mã sự kiện từ effective_from; bộ hạch toán chọn quy tắc ACTIVE có effective_from lớn nhất không sau ngày chứng từ (ADR 0033)';

create table acc.posting_rule_line (
    id              uuid        primary key,
    tenant_id       uuid        not null,
    posting_rule_id uuid        not null,
    line_no         integer     not null check (line_no > 0),
    side            text        not null check (side in ('DEBIT', 'CREDIT')),
    account_code    varchar(20),                  -- số hiệu cố định (danh mục hoặc tài khoản chi tiết), hoặc
    account_field   varchar(100),                 -- đường dẫn trường của sự kiện chứa số hiệu
    amount_field    varchar(100) not null,        -- đường dẫn trường số tiền (VND nguyên không âm; 0 thì bỏ dòng)
    foreach_field   varchar(100),                 -- lặp theo danh sách này; đường dẫn bắt đầu bằng "line." đọc trong phần tử
    partner_type    text check (partner_type in ('CUSTOMER', 'SUPPLIER')),
    partner_field   varchar(100),                 -- đường dẫn trường id đối tượng công nợ
    org_unit_field  varchar(100),                 -- đường dẫn trường id đơn vị chịu chi phí
    version         bigint      not null,
    created_at      timestamptz not null,
    created_by      uuid        not null,
    updated_at      timestamptz not null,
    updated_by      uuid        not null,
    constraint posting_rule_line_account_ck check ((account_code is null) <> (account_field is null)),
    constraint posting_rule_line_partner_ck check ((partner_type is null) = (partner_field is null)),
    constraint posting_rule_line_rule_fk
        foreign key (tenant_id, posting_rule_id) references acc.posting_rule (tenant_id, id)
);

create unique index posting_rule_line_rule_no_uq on acc.posting_rule_line (tenant_id, posting_rule_id, line_no);

alter table acc.posting_rule_line enable row level security;
alter table acc.posting_rule_line force row level security;
create policy posting_rule_line_tenant_isolation on acc.posting_rule_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table acc.posting_rule_line is 'Dòng của quy tắc hạch toán: bên Nợ/Có, tài khoản (số hiệu cố định hoặc đường dẫn trường), đường dẫn số tiền, lặp theo danh sách, đối tượng và đơn vị (ADR 0033)';

create table acc.posting_event (
    id               uuid         primary key,
    tenant_id        uuid         not null,
    event_id         uuid         not null,       -- id của plt.outbox_event, không khóa ngoại (outbox dọn sự kiện DONE)
    event_type       varchar(100) not null,       -- <module>.<Tên> của outbox
    event_code       varchar(20)  not null,       -- mã sự kiện của mục 6
    document_type    varchar(30),                 -- chứng từ nguồn (đọc từ nội dung; null khi nội dung hỏng)
    document_id      uuid,
    doc_no           varchar(30),
    doc_date         date,                        -- ngày chứng từ: quyết định kỳ; null khi nội dung hỏng
    payload          jsonb        not null,       -- bản chép nội dung sự kiện để hạch toán lại
    status           text         not null check (status in ('POSTED', 'ERROR', 'IGNORED')),
    attempts         integer      not null check (attempts > 0),
    error_code       varchar(60),                 -- MEP-… của lần hạch toán gần nhất bị lỗi
    error_detail     text,
    journal_entry_id uuid,
    posting_rule_id  uuid,                        -- quy tắc đã dùng (lần hạch toán thành công, hoặc lỗi sau khi đã chọn quy tắc)
    ignore_reason    varchar(500),
    version          bigint       not null,
    created_at       timestamptz  not null,
    created_by       uuid         not null,
    updated_at       timestamptz  not null,
    updated_by       uuid         not null,
    constraint posting_event_tenant_id_uq unique (tenant_id, id),
    constraint posting_event_posted_ck check ((status = 'POSTED') = (journal_entry_id is not null)),
    constraint posting_event_error_ck check (status <> 'ERROR' or error_code is not null),
    constraint posting_event_ignored_ck check ((status = 'IGNORED') = (ignore_reason is not null)),
    constraint posting_event_entry_fk
        foreign key (tenant_id, journal_entry_id) references acc.journal_entry (tenant_id, id),
    constraint posting_event_rule_fk
        foreign key (tenant_id, posting_rule_id) references acc.posting_rule (tenant_id, id)
);

-- Một sự kiện một dòng: handler chạy lại thấy dòng đã có và không hạch toán lần hai.
create unique index posting_event_event_uq on acc.posting_event (tenant_id, event_id);
create unique index posting_event_entry_uq on acc.posting_event (tenant_id, journal_entry_id);
create index posting_event_rule_idx on acc.posting_event (tenant_id, posting_rule_id);
-- Hàng đợi lỗi và khóa kỳ đếm dòng ERROR theo ngày.
create index posting_event_error_idx on acc.posting_event (tenant_id, doc_date) where status = 'ERROR';

alter table acc.posting_event enable row level security;
alter table acc.posting_event force row level security;
create policy posting_event_tenant_isolation on acc.posting_event
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on acc.posting_event from mep_app;
-- payload chép nguyên nội dung sự kiện (sau này có lương từng người): role báo cáo không đọc, như plt.outbox_event.
revoke select on acc.posting_event from mep_readonly;

-- POSTED và IGNORED là trạng thái cuối: không đổi dòng nữa (MEP08). Dòng mới không được ở IGNORED (bỏ qua là việc của người).
create function acc.guard_posting_event_status()
    returns trigger
    language plpgsql
as $function$
begin
    if tg_op = 'INSERT' then
        if new.status = 'IGNORED' then
            raise exception using errcode = 'MEP08',
                message = 'Sự kiện hạch toán mới phải ở POSTED hoặc ERROR';
        end if;
        return new;
    end if;
    if old.status in ('POSTED', 'IGNORED') then
        raise exception using errcode = 'MEP08',
            message = format('Sự kiện hạch toán %s đã %s, không đổi được', old.id, old.status);
    end if;
    return new;
end;
$function$;

create trigger posting_event_guard_status before insert or update on acc.posting_event
    for each row execute function acc.guard_posting_event_status();

comment on table acc.posting_event is 'Hàng đợi của bộ hạch toán: mỗi sự kiện outbox nhận được là một dòng POSTED (có bút toán), ERROR (kế toán sửa rồi hạch toán lại) hoặc IGNORED (bỏ qua có lý do); POSTED và IGNORED là cuối (MEP08, ADR 0033)';
comment on column acc.posting_event.payload is 'Bản chép nội dung sự kiện outbox: outbox dọn sự kiện DONE sau hạn lưu, hạch toán lại đọc ở đây';
