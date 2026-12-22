-- Fixture của SchemaLintIT, KHÔNG phải migration Flyway: test chạy file này trong một transaction rồi rollback.
-- Các bảng đúng mọi quy ước, SchemaLinter không được báo gì: bảng tenant, bảng dùng chung, bảng dòng có khóa ngoại,
-- bảng phân vùng có RLS đủ bộ ở cả bảng cha lẫn từng partition con.
create schema lint_good;

-- Bảng dùng chung cho mọi tenant: không có tenant_id, comment bắt đầu bằng "global:".
create table lint_good.country (
    id uuid primary key,
    iso_code varchar(2) not null
);
comment on table lint_good.country is 'global: danh mục quốc gia dùng chung cho mọi tenant';

-- Bảng tenant đầy đủ: khóa chính uuid, tenant_id uuid not null, RLS enable + force + policy chuẩn, comment.
-- unique (tenant_id, id) là đích của khóa ngoại ghép từ bảng dòng; country_id là khóa ngoại một cột sang bảng dùng chung
-- (không có tenant_id nên không cần ghép).
create table lint_good.document (
    id uuid primary key,
    tenant_id uuid not null,
    code varchar(30) not null,
    status text not null check (status in ('DRAFT', 'POSTED')),
    total numeric(19,0) not null,
    created_at timestamptz not null,
    country_id uuid references lint_good.country (id),
    constraint document_tenant_id_uq unique (tenant_id, id)
);
comment on table lint_good.document is 'Đầu chứng từ mẫu hợp lệ';
create index document_country_idx on lint_good.document (country_id);
alter table lint_good.document enable row level security;
alter table lint_good.document force row level security;
create policy document_tenant_isolation on lint_good.document
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Bảng dòng: khóa ngoại ghép (tenant_id, document_id) tới bảng đầu cùng schema, buộc dòng và đầu cùng tenant; index duy nhất
-- bắt đầu bằng đúng các cột khóa ngoại (kèm cột thứ tự dòng).
create table lint_good.document_line (
    id uuid primary key,
    tenant_id uuid not null,
    document_id uuid not null,
    line_no integer not null,
    quantity numeric(19,4) not null,
    unit_price numeric(19,4) not null,
    constraint document_line_document_fk
        foreign key (tenant_id, document_id) references lint_good.document (tenant_id, id)
);
comment on table lint_good.document_line is 'Dòng chứng từ mẫu hợp lệ';
create unique index document_line_document_no_uq on lint_good.document_line (tenant_id, document_id, line_no);
alter table lint_good.document_line enable row level security;
alter table lint_good.document_line force row level security;
create policy document_line_tenant_isolation on lint_good.document_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Bảng phân vùng: PostgreSQL không áp policy của bảng cha khi truy cập thẳng partition con, nên cả cha lẫn từng
-- partition con đều bật RLS, FORCE và có policy chuẩn. Partition con không cần comment.
create table lint_good.event (
    id uuid primary key,
    tenant_id uuid not null,
    payload text not null
) partition by hash (id);
comment on table lint_good.event is 'Bảng phân vùng hợp lệ: RLS đủ bộ ở cha và ở từng partition con';
alter table lint_good.event enable row level security;
alter table lint_good.event force row level security;
create policy event_tenant_isolation on lint_good.event
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create table lint_good.event_p0 partition of lint_good.event for values with (modulus 2, remainder 0);
alter table lint_good.event_p0 enable row level security;
alter table lint_good.event_p0 force row level security;
create policy event_p0_tenant_isolation on lint_good.event_p0
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create table lint_good.event_p1 partition of lint_good.event for values with (modulus 2, remainder 1);
alter table lint_good.event_p1 enable row level security;
alter table lint_good.event_p1 force row level security;
create policy event_p1_tenant_isolation on lint_good.event_p1
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Hàm SECURITY DEFINER đúng quy ước (ADR 0016): chủ mep_cross_tenant (mep_owner SET ROLE sang nó để tạo), search_path cố định
-- pg_catalog, pg_temp, PUBLIC bị thu execute và chỉ cấp cho mep_app. Thân hàm dùng chuỗi trong dấu nháy đơn vì trình chạy
-- script tách câu lệnh theo dấu chấm phẩy.
grant usage, create on schema lint_good to mep_cross_tenant;
set role mep_cross_tenant;
create function lint_good.safe_definer() returns integer
    language sql security definer set search_path = pg_catalog, pg_temp
    as 'select 1';
revoke all on function lint_good.safe_definer() from public;
grant execute on function lint_good.safe_definer() to mep_app;
reset role;

-- Hàm security invoker thường: ba luật hàm definer không áp dụng.
create function lint_good.plain_invoker() returns integer
    language sql
    as 'select 1';

-- Chứng từ đúng khung (mục 12.2): ba trigger dùng chung của bảng đầu; khóa ngoại tự trỏ của phiếu đảo không phải dòng.
create table lint_good.voucher (
    id uuid primary key,
    tenant_id uuid not null,
    status text not null check (status in ('DRAFT', 'POSTED')),
    doc_no varchar(30),
    doc_date date not null,
    retention_class varchar(4) not null,
    retention_until date,
    content_hash char(64),
    reversal_of_id uuid,
    unique (tenant_id, id),
    constraint voucher_reversal_fk foreign key (tenant_id, reversal_of_id) references lint_good.voucher (tenant_id, id)
);
create index voucher_reversal_idx on lint_good.voucher (tenant_id, reversal_of_id);
comment on table lint_good.voucher is 'Chứng từ hợp lệ: đủ ba trigger chặn của khung chứng từ';
alter table lint_good.voucher enable row level security;
alter table lint_good.voucher force row level security;
create policy voucher_tenant_isolation on lint_good.voucher
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger voucher_forbid_delete before delete on lint_good.voucher
    for each row execute function plt.forbid_delete_unless_draft();
create trigger voucher_forbid_change_when_posted before update on lint_good.voucher
    for each row execute function plt.forbid_change_when_posted();
create trigger voucher_forbid_status_regression before update on lint_good.voucher
    for each row execute function plt.forbid_status_regression();

-- Dòng của chứng từ: trigger bảo vệ dòng nhận đúng bảng chứng từ.
create table lint_good.voucher_line (
    id uuid primary key,
    tenant_id uuid not null,
    voucher_id uuid not null,
    constraint voucher_line_voucher_fk foreign key (tenant_id, voucher_id) references lint_good.voucher (tenant_id, id)
);
create index voucher_line_voucher_idx on lint_good.voucher_line (tenant_id, voucher_id);
comment on table lint_good.voucher_line is 'Dòng chứng từ hợp lệ';
alter table lint_good.voucher_line enable row level security;
alter table lint_good.voucher_line force row level security;
create policy voucher_line_tenant_isolation on lint_good.voucher_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger voucher_line_forbid_change_when_header_posted
    before insert or update or delete on lint_good.voucher_line
    for each row execute function plt.forbid_line_change_when_header_posted('lint_good.voucher', 'voucher_id');

-- Thẻ một – một sinh từ chứng từ (như acc.fixed_asset): chỉ mục duy nhất trên khóa ngoại nên không phải dòng, sửa được sau
-- khi chứng từ đã ghi sổ.
create table lint_good.voucher_card (
    id uuid primary key,
    tenant_id uuid not null,
    voucher_id uuid,
    constraint voucher_card_voucher_fk foreign key (tenant_id, voucher_id) references lint_good.voucher (tenant_id, id)
);
create unique index voucher_card_voucher_uq on lint_good.voucher_card (tenant_id, voucher_id);
comment on table lint_good.voucher_card is 'Thẻ một – một sinh từ chứng từ, không phải dòng';
alter table lint_good.voucher_card enable row level security;
alter table lint_good.voucher_card force row level security;
create policy voucher_card_tenant_isolation on lint_good.voucher_card
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
