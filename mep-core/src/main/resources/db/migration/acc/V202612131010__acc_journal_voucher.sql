-- Phiếu kế toán (bút toán thủ công) theo khung chứng từ (ADR 0032, ADR 0017) — module accounting, schema acc.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Phiếu là chứng từ: Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ; duyệt đủ cấp thì cùng transaction ghi một bút toán MANUAL vào
-- acc.journal_entry rồi chuyển phiếu sang POSTED. Sai thì lập phiếu đảo (reversal_of_id), không sửa, không xóa.

create table acc.journal_voucher (
    id               uuid        primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id        uuid        not null,
    org_unit_id      uuid        not null,          -- pháp nhân/chi nhánh lập phiếu; id của md.org_unit, không khóa ngoại
    doc_date         date        not null,          -- ngày chứng từ = ngày hạch toán: quyết định kỳ kế toán
    doc_no           varchar(30),                   -- PKT-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status           text        not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                          -- phiếu bị đảo, nếu đây là phiếu đảo; mỗi phiếu chỉ có một phiếu đảo
    retention_class  varchar(4)  not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,                          -- cuối năm dương lịch chứa chứng từ + số năm lưu trữ (mục 12)
    content_hash     char(64),                      -- SHA-256 khi ghi sổ (mục 12.2)
    description      text        not null,          -- diễn giải của phiếu
    version          bigint      not null,          -- khóa lạc quan (@Version)
    created_at       timestamptz not null,          -- ứng dụng đặt theo Clock, không default now()
    created_by       uuid        not null,
    updated_at       timestamptz not null,
    updated_by       uuid        not null,
    constraint journal_voucher_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint journal_voucher_tenant_id_uq unique (tenant_id, id),
    constraint journal_voucher_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.journal_voucher (tenant_id, id)
);

create unique index journal_voucher_doc_no_uq on acc.journal_voucher (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một phiếu (null không trùng nhau).
create unique index journal_voucher_reversal_uq on acc.journal_voucher (tenant_id, reversal_of_id);
-- Khóa kỳ đếm phiếu chưa ghi sổ có ngày trong kỳ.
create index journal_voucher_date_idx on acc.journal_voucher (tenant_id, doc_date);

alter table acc.journal_voucher enable row level security;
alter table acc.journal_voucher force row level security;
create policy journal_voucher_tenant_isolation on acc.journal_voucher
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Không xóa cứng, không sửa khi đã ghi sổ, không lùi trạng thái đã duyệt (mục 12.2): hàm trigger dùng chung của plt
-- (SQLSTATE MEP01, MEP02, MEP04). Trigger before chạy theo thứ tự tên: _forbid_change_when_posted đứng trước
-- _forbid_status_regression để dòng POSTED báo MEP02 trước.
create trigger journal_voucher_forbid_delete before delete on acc.journal_voucher
    for each row execute function plt.forbid_delete_unless_draft();
create trigger journal_voucher_forbid_change_when_posted before update on acc.journal_voucher
    for each row execute function plt.forbid_change_when_posted();
create trigger journal_voucher_forbid_status_regression before update on acc.journal_voucher
    for each row execute function plt.forbid_status_regression();

comment on table acc.journal_voucher is 'Phiếu kế toán (bút toán thủ công): chứng từ theo khung, duyệt đủ cấp thì ghi một bút toán MANUAL vào sổ cái và chuyển POSTED; sai thì phiếu đảo (ADR 0032)';
comment on column acc.journal_voucher.reversal_of_id is 'Phiếu kế toán bị đảo; duy nhất nên mỗi phiếu có tối đa một phiếu đảo (kể cả phiếu đảo còn nháp)';

create table acc.journal_voucher_line (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    journal_voucher_id uuid          not null,
    line_no            integer       not null,
    account_code       varchar(20)   not null,       -- số hiệu tài khoản như người lập nhập; kiểm hạch toán được lúc trình và lúc duyệt
    debit              numeric(19,0) not null,
    credit             numeric(19,0) not null,
    description        text,
    partner_type       text,                         -- CUSTOMER | SUPPLIER
    partner_id         uuid,                         -- id của md.customer hoặc md.supplier, không khóa ngoại
    org_unit_id        uuid,                         -- đơn vị chịu chi phí; id của md.org_unit, không khóa ngoại
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint journal_voucher_line_side_ck check (
        debit >= 0 and credit >= 0 and ((debit > 0 and credit = 0) or (credit > 0 and debit = 0))),
    constraint journal_voucher_line_line_no_ck check (line_no > 0),
    constraint journal_voucher_line_partner_type_ck check (partner_type in ('CUSTOMER', 'SUPPLIER')),
    constraint journal_voucher_line_partner_ck check ((partner_type is null) = (partner_id is null)),
    constraint journal_voucher_line_voucher_fk
        foreign key (tenant_id, journal_voucher_id) references acc.journal_voucher (tenant_id, id)
);

create unique index journal_voucher_line_voucher_no_uq on acc.journal_voucher_line (tenant_id, journal_voucher_id, line_no);

alter table acc.journal_voucher_line enable row level security;
alter table acc.journal_voucher_line force row level security;
create policy journal_voucher_line_tenant_isolation on acc.journal_voucher_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger journal_voucher_line_forbid_change_when_header_posted
    before insert or update or delete on acc.journal_voucher_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.journal_voucher', 'journal_voucher_id');

comment on table acc.journal_voucher_line is 'Dòng của phiếu kế toán: mỗi dòng đúng một bên Nợ hoặc Có dương (VND), kèm đối tượng công nợ và đơn vị chịu chi phí (ADR 0032)';
