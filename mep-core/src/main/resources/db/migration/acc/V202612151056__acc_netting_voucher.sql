-- Chứng từ bù trừ công nợ ACC-NET (ADR 0034, mục 3 và "Cập nhật 2026-12-15 (lát 3)") — module accounting, schema acc.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Chứng từ theo khung: Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ. Duyệt đủ cấp thì cùng transaction ghi một bút toán MANUAL
-- (Nợ 331 nhà cung cấp / Có 131 khách hàng, mỗi dòng chứng từ một dòng bút toán) rồi khớp NETTING từng dòng với khoản mở mà
-- nó chọn. Sai thì phiếu đảo (reversal_of_id): đảo bút toán hủy các lần khớp NETTING của bút toán gốc rồi khớp đảo.

create table acc.netting_voucher (
    id               uuid          primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id        uuid          not null,
    org_unit_id      uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date         date          not null,          -- ngày chứng từ = ngày hạch toán: quyết định kỳ kế toán
    doc_no           varchar(30),                     -- BTCN-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status           text          not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                            -- chứng từ bù trừ bị đảo, nếu đây là phiếu đảo
    retention_class  varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,                            -- cuối năm dương lịch chứa chứng từ + số năm lưu trữ (mục 12)
    content_hash     char(64),                        -- SHA-256 khi ghi sổ (mục 12.2)
    customer_id      uuid          not null,          -- id của md.customer, không khóa ngoại
    supplier_id      uuid          not null,          -- id của md.supplier, không khóa ngoại
    minutes_no       varchar(50)   not null,          -- số biên bản đối chiếu hai bên ký (mục 3)
    minutes_date     date          not null,          -- ngày biên bản đối chiếu
    amount           numeric(19,0) not null,          -- số bù trừ = tổng dòng phải thu = tổng dòng phải trả
    description      text          not null,
    version          bigint        not null,          -- khóa lạc quan (@Version)
    created_at       timestamptz   not null,          -- ứng dụng đặt theo Clock, không default now()
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint netting_voucher_amount_ck check (amount >= 0),
    constraint netting_voucher_minutes_date_ck check (minutes_date <= doc_date),
    constraint netting_voucher_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint netting_voucher_tenant_id_uq unique (tenant_id, id),
    constraint netting_voucher_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.netting_voucher (tenant_id, id)
);

create unique index netting_voucher_doc_no_uq on acc.netting_voucher (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index netting_voucher_reversal_uq on acc.netting_voucher (tenant_id, reversal_of_id);
-- Khóa kỳ đếm chứng từ chưa ghi sổ có ngày trong kỳ.
create index netting_voucher_date_idx on acc.netting_voucher (tenant_id, doc_date);
create index netting_voucher_customer_idx on acc.netting_voucher (tenant_id, customer_id);

alter table acc.netting_voucher enable row level security;
alter table acc.netting_voucher force row level security;
create policy netting_voucher_tenant_isolation on acc.netting_voucher
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Không xóa cứng, không sửa khi đã ghi sổ, không lùi trạng thái đã duyệt (mục 12.2): hàm trigger dùng chung của plt
-- (SQLSTATE MEP01, MEP02, MEP04). Trigger before chạy theo thứ tự tên: _forbid_change_when_posted đứng trước
-- _forbid_status_regression để dòng POSTED báo MEP02 trước.
create trigger netting_voucher_forbid_delete before delete on acc.netting_voucher
    for each row execute function plt.forbid_delete_unless_draft();
create trigger netting_voucher_forbid_change_when_posted before update on acc.netting_voucher
    for each row execute function plt.forbid_change_when_posted();
create trigger netting_voucher_forbid_status_regression before update on acc.netting_voucher
    for each row execute function plt.forbid_status_regression();

comment on table acc.netting_voucher is 'Chứng từ bù trừ công nợ ACC-NET giữa khách hàng và nhà cung cấp đã liên kết: duyệt đủ cấp thì ghi Nợ 331 / Có 131 và khớp NETTING các khoản mở đã chọn; sai thì phiếu đảo (ADR 0034)';
comment on column acc.netting_voucher.reversal_of_id is 'Chứng từ bù trừ bị đảo; duy nhất nên mỗi chứng từ có tối đa một phiếu đảo (kể cả phiếu đảo còn nháp)';

create table acc.netting_voucher_line (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    netting_voucher_id uuid          not null,
    line_no            integer       not null,
    open_item_id       uuid          not null,       -- khoản mở được bù trừ: phải thu 131 bên Nợ hoặc phải trả 331 bên Có
    partner_type       text          not null,       -- CUSTOMER (dòng phải thu) | SUPPLIER (dòng phải trả)
    account_code       varchar(20)   not null,       -- tài khoản của khoản mở, chép lúc lập để dựng bút toán
    amount             numeric(19,0) not null,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint netting_voucher_line_amount_ck check (amount > 0),
    constraint netting_voucher_line_line_no_ck check (line_no > 0),
    constraint netting_voucher_line_partner_type_ck check (partner_type in ('CUSTOMER', 'SUPPLIER')),
    constraint netting_voucher_line_voucher_fk
        foreign key (tenant_id, netting_voucher_id) references acc.netting_voucher (tenant_id, id),
    constraint netting_voucher_line_open_item_fk
        foreign key (tenant_id, open_item_id) references acc.open_item (tenant_id, id)
);

create unique index netting_voucher_line_voucher_no_uq on acc.netting_voucher_line (tenant_id, netting_voucher_id, line_no);
create index netting_voucher_line_open_item_idx on acc.netting_voucher_line (tenant_id, open_item_id);

alter table acc.netting_voucher_line enable row level security;
alter table acc.netting_voucher_line force row level security;
create policy netting_voucher_line_tenant_isolation on acc.netting_voucher_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger netting_voucher_line_forbid_change_when_header_posted
    before insert or update or delete on acc.netting_voucher_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.netting_voucher', 'netting_voucher_id');

comment on table acc.netting_voucher_line is 'Dòng của chứng từ bù trừ: một khoản mở phải thu (131, khách hàng) hoặc phải trả (331, nhà cung cấp) và số bù trừ của nó (ADR 0034)';

-- Lần khớp NETTING chỉ được hủy khi bút toán bù trừ của nó đã bị đảo (OpenItemBook gỡ nó ngay sau khi ghi bút toán đảo,
-- ADR 0034 "Cập nhật … lát 3"): thay ràng buộc cấm hẳn của lát 2 bằng điều kiện trong trigger MEP08, để mep_app (có quyền
-- update cột status) không hủy được lần khớp NETTING bằng một câu update thường. API hủy khớp vẫn từ chối NETTING.
alter table acc.clearing drop constraint clearing_netting_ck;

create or replace function acc.guard_clearing_status()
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
    if old.kind = 'NETTING' and new.status = 'CANCELLED'
        and not exists (select 1 from acc.journal_entry where reversal_of_id = old.journal_entry_id) then
        raise exception using errcode = 'MEP08',
            message = format('Lần khớp bù trừ %s chỉ hủy được khi bút toán của nó đã bị đảo', old.id);
    end if;
    return new;
end;
$function$;
