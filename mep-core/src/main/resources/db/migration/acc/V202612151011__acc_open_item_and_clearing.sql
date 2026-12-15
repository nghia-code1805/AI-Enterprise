-- Công nợ mở và khớp công nợ (ADR 0034, việc 3 của GĐ 1, lát 2).
--
-- acc.open_item: mỗi dòng sổ cái trên tài khoản cấp 1 131 hoặc 331 có đối tượng là một khoản mở, do GeneralLedger.post ghi cùng
-- transaction với bút toán. Ứng dụng chỉ được đổi số còn mở (khi khớp hoặc hủy khớp), không sửa gì khác, không xóa.
-- acc.clearing + acc.clearing_line: một lần khớp nối các khoản mở cùng tài khoản và đối tượng, phần khớp bên Nợ bằng bên Có.
-- Hủy lần khớp là đổi trạng thái (giữ lịch sử); dòng của lần khớp chỉ thêm.

-- ---------------------------------------------------------------- acc.journal_line

-- Khóa ngoại ghép từ khoản mở về dòng sổ cái cần unique (tenant_id, id) ở bảng đích.
alter table acc.journal_line add constraint journal_line_tenant_id_uq unique (tenant_id, id);

-- ---------------------------------------------------------------- acc.open_item

create table acc.open_item (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    journal_entry_id uuid          not null,
    journal_line_id  uuid          not null,
    account_code     varchar(20)   not null,          -- số hiệu của dòng sổ cái (131, 331 hoặc tài khoản chi tiết dưới chúng)
    system_code      varchar(10)   not null,          -- tài khoản cấp 1: 131 hoặc 331
    partner_type     text          not null,          -- CUSTOMER với 131, SUPPLIER với 331
    partner_id       uuid          not null,          -- id của md.customer hoặc md.supplier, không khóa ngoại
    org_unit_id      uuid          not null,          -- đơn vị của bút toán; id của md.org_unit, không khóa ngoại
    side             text          not null,          -- DEBIT | CREDIT: bên của dòng sổ cái
    amount           numeric(19,0) not null,
    open_amount      numeric(19,0) not null,          -- số còn mở; về 0 thì CLEARED
    status           text          not null,          -- OPEN | CLEARED
    doc_date         date          not null,          -- ngày hạch toán của bút toán
    due_date         date,                            -- hạn thanh toán, nếu nguồn ghi sổ đưa
    source_doc_type  varchar(30)   not null,
    source_doc_id    uuid          not null,
    source_doc_no    varchar(30),
    settles_doc_type varchar(30),                     -- chứng từ mà dòng này đóng (khớp đích danh), nếu có
    settles_doc_id   uuid,
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint open_item_tenant_id_uq unique (tenant_id, id),
    constraint open_item_system_code_ck check (
        (system_code = '131' and partner_type = 'CUSTOMER') or (system_code = '331' and partner_type = 'SUPPLIER')),
    constraint open_item_account_ck check (starts_with(account_code, system_code)),
    constraint open_item_side_ck check (side in ('DEBIT', 'CREDIT')),
    constraint open_item_status_ck check (status in ('OPEN', 'CLEARED')),
    constraint open_item_amount_ck check (amount > 0 and open_amount >= 0 and open_amount <= amount),
    constraint open_item_cleared_ck check ((status = 'CLEARED') = (open_amount = 0)),
    constraint open_item_settles_ck check ((settles_doc_type is null) = (settles_doc_id is null)),
    constraint open_item_entry_fk foreign key (tenant_id, journal_entry_id) references acc.journal_entry (tenant_id, id),
    constraint open_item_line_fk foreign key (tenant_id, journal_line_id) references acc.journal_line (tenant_id, id)
);

create unique index open_item_line_uq on acc.open_item (tenant_id, journal_line_id);
create index open_item_entry_idx on acc.open_item (tenant_id, journal_entry_id);
create index open_item_partner_idx on acc.open_item (tenant_id, partner_id, account_code, status);
create index open_item_source_idx on acc.open_item (tenant_id, source_doc_type, source_doc_id);
create index open_item_settles_idx on acc.open_item (tenant_id, settles_doc_type, settles_doc_id);

comment on table acc.open_item is 'Khoản công nợ mở: mỗi dòng sổ cái 131/331 có đối tượng là một khoản, số còn mở giảm khi khớp; tổng số còn mở theo tài khoản và đối tượng (Nợ trừ Có) bằng số dư sổ cái (ADR 0034)';
comment on column acc.open_item.open_amount is 'Số còn mở, từ 0 tới amount; chỉ khớp và hủy khớp đổi cột này';
comment on column acc.open_item.settles_doc_id is 'Chứng từ mà dòng sổ cái chỉ đích danh là đóng (thu tiền cho hóa đơn X): khoản mở của X khớp với khoản này bất kể bên nào ghi sổ trước';

alter table acc.open_item enable row level security;
alter table acc.open_item force row level security;
create policy open_item_tenant_isolation on acc.open_item
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Khoản mở là phần chi tiết của sổ cái: không xóa, chỉ đổi số còn mở và dấu vết sửa.
revoke update, delete, truncate on acc.open_item from mep_app;
grant update (open_amount, status, version, updated_at, updated_by) on acc.open_item to mep_app;

-- ---------------------------------------------------------------- acc.clearing

create table acc.clearing (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    kind             text          not null,          -- REFERENCE | REVERSAL | MANUAL | NETTING
    account_code     varchar(20)   not null,
    partner_type     text          not null,
    partner_id       uuid          not null,          -- id của md.customer hoặc md.supplier, không khóa ngoại
    amount           numeric(19,0) not null,          -- tổng phần khớp của một bên
    journal_entry_id uuid,                            -- bút toán sinh lần khớp; trống với khớp tay
    note             varchar(500),
    status           text          not null,          -- ACTIVE | CANCELLED
    cancel_reason    varchar(500),
    cancelled_at     timestamptz,
    cancelled_by     uuid,
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint clearing_tenant_id_uq unique (tenant_id, id),
    constraint clearing_kind_ck check (kind in ('REFERENCE', 'REVERSAL', 'MANUAL', 'NETTING')),
    constraint clearing_partner_type_ck check (partner_type in ('CUSTOMER', 'SUPPLIER')),
    constraint clearing_status_ck check (status in ('ACTIVE', 'CANCELLED')),
    constraint clearing_amount_ck check (amount > 0),
    constraint clearing_entry_ck check ((kind = 'MANUAL') = (journal_entry_id is null)),
    constraint clearing_cancel_ck check (
        (status = 'CANCELLED') = (cancelled_at is not null)
        and (cancelled_at is null) = (cancelled_by is null)
        and (cancelled_at is null) = (cancel_reason is null)),
    constraint clearing_netting_ck check (not (kind = 'NETTING' and status = 'CANCELLED')),
    constraint clearing_entry_fk foreign key (tenant_id, journal_entry_id) references acc.journal_entry (tenant_id, id)
);

create index clearing_entry_idx on acc.clearing (tenant_id, journal_entry_id);
create index clearing_partner_idx on acc.clearing (tenant_id, partner_id, created_at);

comment on table acc.clearing is 'Lần khớp công nợ: đích danh theo chứng từ (REFERENCE), khi đảo bút toán (REVERSAL), bằng tay (MANUAL) hoặc của chứng từ bù trừ (NETTING); hủy là đổi trạng thái, trả số đã khớp về các khoản mở (ADR 0034)';

alter table acc.clearing enable row level security;
alter table acc.clearing force row level security;
create policy clearing_tenant_isolation on acc.clearing
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- mep_app chỉ đổi trạng thái hủy và dấu vết sửa; loại, đối tượng, số khớp không đổi sau khi ghi.
revoke update, delete, truncate on acc.clearing from mep_app;
grant update (status, cancel_reason, cancelled_at, cancelled_by, version, updated_at, updated_by) on acc.clearing to mep_app;

-- Lần khớp đã hủy là cuối: số đã trả về khoản mở không bị trừ lại, nên đặt lại ACTIVE làm lệch công nợ.
create function acc.guard_clearing_status()
    returns trigger
    language plpgsql
as $function$
begin
    if tg_op = 'INSERT' then
        if new.status <> 'ACTIVE' then
            raise exception using errcode = 'MEP08',
                message = 'Lần khớp mới phải ở ACTIVE';
        end if;
        return new;
    end if;
    if old.status = 'CANCELLED' then
        raise exception using errcode = 'MEP08',
            message = format('Lần khớp %s đã hủy, không đổi được', old.id);
    end if;
    return new;
end;
$function$;

create trigger clearing_guard_status before insert or update on acc.clearing
    for each row execute function acc.guard_clearing_status();

-- ---------------------------------------------------------------- acc.clearing_line

create table acc.clearing_line (
    id           uuid          primary key,
    tenant_id    uuid          not null,
    clearing_id  uuid          not null,
    open_item_id uuid          not null,
    amount       numeric(19,0) not null,              -- phần của khoản mở được khớp ở lần này
    created_at   timestamptz   not null,
    created_by   uuid          not null,
    constraint clearing_line_amount_ck check (amount > 0),
    constraint clearing_line_clearing_fk foreign key (tenant_id, clearing_id) references acc.clearing (tenant_id, id),
    constraint clearing_line_open_item_fk foreign key (tenant_id, open_item_id) references acc.open_item (tenant_id, id)
);

create unique index clearing_line_item_uq on acc.clearing_line (tenant_id, clearing_id, open_item_id);
create index clearing_line_open_item_idx on acc.clearing_line (tenant_id, open_item_id);

comment on table acc.clearing_line is 'Dòng của lần khớp, chỉ thêm: khoản mở và phần được khớp; tổng phần bên Nợ bằng tổng phần bên Có (ADR 0034)';

alter table acc.clearing_line enable row level security;
alter table acc.clearing_line force row level security;
create policy clearing_line_tenant_isolation on acc.clearing_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on acc.clearing_line from mep_app;
create trigger clearing_line_append_only before update or delete on acc.clearing_line
    for each row execute function plt.append_only();
create trigger clearing_line_forbid_truncate before truncate on acc.clearing_line
    for each statement execute function plt.append_only();

-- ---------------------------------------------------------------- acc.posting_rule_line

-- Dòng quy tắc chỉ đích danh chứng từ được đóng: loại chứng từ cố định và đường dẫn trường chứa id của nó (ADR 0034).
alter table acc.posting_rule_line
    add column settle_doc_type  varchar(30),
    add column settle_doc_field varchar(100),
    add constraint posting_rule_line_settle_ck check ((settle_doc_type is null) = (settle_doc_field is null));

comment on column acc.posting_rule_line.settle_doc_field is 'Đường dẫn trường id của chứng từ mà dòng này đóng (loại ở settle_doc_type); trường trống thì dòng không chỉ đích danh';
