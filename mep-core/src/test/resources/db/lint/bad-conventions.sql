-- Fixture của SchemaLintIT, KHÔNG phải migration Flyway: test chạy file này trong một transaction rồi rollback.
-- Mỗi bảng vi phạm đúng một luật của SchemaLinter (tên bảng nói lên luật), các mặt khác đều hợp lệ, để chứng minh
-- bộ kiểm bắt được từng luật. Cố ý sai quy ước, đừng sửa cho "đúng".
create schema lint_bad;
create schema lint_bad_other;

-- Bảng đích cho khóa ngoại chéo schema (schema phụ này không được kiểm).
create table lint_bad_other.target (
    id uuid primary key
);

-- Bảng cha hợp lệ, làm đích cho khóa ngoại cùng schema; unique (tenant_id, id) là đích của khóa ngoại ghép.
create table lint_bad.parent (
    id uuid primary key,
    tenant_id uuid not null,
    constraint parent_tenant_id_uq unique (tenant_id, id)
);
comment on table lint_bad.parent is 'Bảng cha hợp lệ của fixture';
alter table lint_bad.parent enable row level security;
alter table lint_bad.parent force row level security;
create policy parent_tenant_isolation on lint_bad.parent
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- PRIMARY_KEY_NOT_ID_UUID: khóa chính là bigint.
create table lint_bad.pk_not_uuid (
    id bigint primary key,
    tenant_id uuid not null
);
comment on table lint_bad.pk_not_uuid is 'Khóa chính không phải uuid';
alter table lint_bad.pk_not_uuid enable row level security;
alter table lint_bad.pk_not_uuid force row level security;
create policy pk_not_uuid_tenant_isolation on lint_bad.pk_not_uuid
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- TABLE_COMMENT_MISSING: không có comment.
create table lint_bad.no_comment (
    id uuid primary key,
    tenant_id uuid not null
);
alter table lint_bad.no_comment enable row level security;
alter table lint_bad.no_comment force row level security;
create policy no_comment_tenant_isolation on lint_bad.no_comment
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- GLOBAL_TABLE_WITHOUT_MARKER: không có tenant_id mà comment không bắt đầu bằng "global:".
create table lint_bad.global_without_marker (
    id uuid primary key,
    code varchar(30) not null
);
comment on table lint_bad.global_without_marker is 'Bảng dùng chung nhưng quên đánh dấu';

-- TENANT_ID_NOT_UUID_NOT_NULL: tenant_id kiểu text. Policy phải so text với text để tạo được bảng nên không thể đúng biểu thức
-- chuẩn (::uuid): bảng này còn bị báo thêm TENANT_POLICY_MISSING và TENANT_POLICY_WEAKENED, test chấp nhận phần thừa này.
create table lint_bad.tenant_id_text (
    id uuid primary key,
    tenant_id text not null
);
comment on table lint_bad.tenant_id_text is 'tenant_id kiểu text';
alter table lint_bad.tenant_id_text enable row level security;
alter table lint_bad.tenant_id_text force row level security;
create policy tenant_id_text_tenant_isolation on lint_bad.tenant_id_text
    using (tenant_id = nullif(current_setting('app.tenant_id', true), ''))
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), ''));

-- TENANT_ID_NOT_UUID_NOT_NULL: tenant_id đúng kiểu uuid nhưng cho phép null.
create table lint_bad.tenant_id_nullable (
    id uuid primary key,
    tenant_id uuid
);
comment on table lint_bad.tenant_id_nullable is 'tenant_id cho phép null';
alter table lint_bad.tenant_id_nullable enable row level security;
alter table lint_bad.tenant_id_nullable force row level security;
create policy tenant_id_nullable_tenant_isolation on lint_bad.tenant_id_nullable
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- RLS_NOT_ENABLED: có FORCE và policy nhưng chưa enable.
create table lint_bad.rls_disabled (
    id uuid primary key,
    tenant_id uuid not null
);
comment on table lint_bad.rls_disabled is 'Chưa bật Row-Level Security';
alter table lint_bad.rls_disabled force row level security;
create policy rls_disabled_tenant_isolation on lint_bad.rls_disabled
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- RLS_NOT_FORCED: có enable và policy nhưng thiếu FORCE.
create table lint_bad.rls_not_forced (
    id uuid primary key,
    tenant_id uuid not null
);
comment on table lint_bad.rls_not_forced is 'Chưa force Row-Level Security';
alter table lint_bad.rls_not_forced enable row level security;
create policy rls_not_forced_tenant_isolation on lint_bad.rls_not_forced
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- TENANT_POLICY_MISSING: enable + FORCE nhưng không có policy nào.
create table lint_bad.policy_missing (
    id uuid primary key,
    tenant_id uuid not null
);
comment on table lint_bad.policy_missing is 'Thiếu policy cách ly tenant';
alter table lint_bad.policy_missing enable row level security;
alter table lint_bad.policy_missing force row level security;

-- TENANT_POLICY_MISSING + TENANT_POLICY_WEAKENED: using đúng chuẩn nhưng with check (true) cho ghi sang tenant khác;
-- policy duy nhất này không đạt chuẩn nên vừa không có policy chuẩn vừa bị coi là policy lỏng.
create table lint_bad.policy_weak_check (
    id uuid primary key,
    tenant_id uuid not null
);
comment on table lint_bad.policy_weak_check is 'Policy có with check (true)';
alter table lint_bad.policy_weak_check enable row level security;
alter table lint_bad.policy_weak_check force row level security;
create policy policy_weak_check_tenant_isolation on lint_bad.policy_weak_check
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (true);

-- TENANT_POLICY_MISSING + TENANT_POLICY_WEAKENED: using chứa biểu thức chuẩn nhưng thêm "or true" nên không cách ly gì.
create table lint_bad.policy_or_true (
    id uuid primary key,
    tenant_id uuid not null
);
comment on table lint_bad.policy_or_true is 'Policy có or true';
alter table lint_bad.policy_or_true enable row level security;
alter table lint_bad.policy_or_true force row level security;
create policy policy_or_true_tenant_isolation on lint_bad.policy_or_true
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid or true)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- TENANT_POLICY_WEAKENED (chỉ luật này): có policy chuẩn nhưng thêm một policy permissive for select using (true);
-- policy permissive được OR với nhau nên mọi tenant đọc được mọi dòng.
create table lint_bad.policy_extra_permissive (
    id uuid primary key,
    tenant_id uuid not null
);
comment on table lint_bad.policy_extra_permissive is 'Có policy chuẩn nhưng thêm policy select mở toang';
alter table lint_bad.policy_extra_permissive enable row level security;
alter table lint_bad.policy_extra_permissive force row level security;
create policy policy_extra_permissive_tenant_isolation on lint_bad.policy_extra_permissive
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create policy policy_extra_permissive_select_all on lint_bad.policy_extra_permissive
    for select
    using (true);

-- TENANT_POLICY_MISSING (không kèm WEAKENED): policy chuẩn nhưng là restrictive; không có policy permissive nào
-- thì không dòng nào truy cập được, và luật WEAKENED không báo policy restrictive.
create table lint_bad.policy_restrictive_only (
    id uuid primary key,
    tenant_id uuid not null
);
comment on table lint_bad.policy_restrictive_only is 'Chỉ có policy restrictive';
alter table lint_bad.policy_restrictive_only enable row level security;
alter table lint_bad.policy_restrictive_only force row level security;
create policy policy_restrictive_only_tenant_isolation on lint_bad.policy_restrictive_only
    as restrictive
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- TENANT_POLICY_MISSING + TENANT_POLICY_WEAKENED: policy chuẩn nhưng chỉ áp cho một role, không phải PUBLIC.
create table lint_bad.policy_role_only (
    id uuid primary key,
    tenant_id uuid not null
);
comment on table lint_bad.policy_role_only is 'Policy chỉ áp cho một role';
alter table lint_bad.policy_role_only enable row level security;
alter table lint_bad.policy_role_only force row level security;
create policy policy_role_only_tenant_isolation on lint_bad.policy_role_only
    to mep_app
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- TENANT_POLICY_MISSING + TENANT_POLICY_WEAKENED: biểu thức chuẩn nhưng so với cột khác tenant_id.
create table lint_bad.policy_wrong_column (
    id uuid primary key,
    tenant_id uuid not null,
    owner_id uuid not null
);
comment on table lint_bad.policy_wrong_column is 'Policy so sánh sai cột';
alter table lint_bad.policy_wrong_column enable row level security;
alter table lint_bad.policy_wrong_column force row level security;
create policy policy_wrong_column_tenant_isolation on lint_bad.policy_wrong_column
    using (owner_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (owner_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- FLOATING_POINT_OR_MONEY_COLUMN: ba kiểu bị cấm trên ba cột.
create table lint_bad.float_column (
    id uuid primary key,
    tenant_id uuid not null,
    ratio double precision not null,
    weight real not null,
    price money not null
);
comment on table lint_bad.float_column is 'Cột dấu phẩy động và money';
alter table lint_bad.float_column enable row level security;
alter table lint_bad.float_column force row level security;
create policy float_column_tenant_isolation on lint_bad.float_column
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- NUMERIC_WITHOUT_PRECISION: numeric không khai báo độ chính xác (cột precise có đủ nên không bị báo).
create table lint_bad.unbounded_numeric (
    id uuid primary key,
    tenant_id uuid not null,
    amount numeric not null,
    precise numeric(19,4) not null
);
comment on table lint_bad.unbounded_numeric is 'Cột numeric không có độ chính xác';
alter table lint_bad.unbounded_numeric enable row level security;
alter table lint_bad.unbounded_numeric force row level security;
create policy unbounded_numeric_tenant_isolation on lint_bad.unbounded_numeric
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- TIMESTAMP_WITHOUT_TIME_ZONE: timestamp trần (cột aware là timestamptz nên không bị báo).
create table lint_bad.naive_timestamp (
    id uuid primary key,
    tenant_id uuid not null,
    created_at timestamp not null,
    aware_at timestamptz not null
);
comment on table lint_bad.naive_timestamp is 'Cột timestamp thiếu múi giờ';
alter table lint_bad.naive_timestamp enable row level security;
alter table lint_bad.naive_timestamp force row level security;
create policy naive_timestamp_tenant_isolation on lint_bad.naive_timestamp
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- CROSS_SCHEMA_FOREIGN_KEY: khóa ngoại sang schema khác (có index để không kéo theo FOREIGN_KEY_WITHOUT_INDEX).
create table lint_bad.cross_schema_fk (
    id uuid primary key,
    tenant_id uuid not null,
    target_id uuid not null references lint_bad_other.target (id)
);
comment on table lint_bad.cross_schema_fk is 'Khóa ngoại chéo schema';
create index cross_schema_fk_target_idx on lint_bad.cross_schema_fk (target_id);
alter table lint_bad.cross_schema_fk enable row level security;
alter table lint_bad.cross_schema_fk force row level security;
create policy cross_schema_fk_tenant_isolation on lint_bad.cross_schema_fk
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- FOREIGN_KEY_WITHOUT_INDEX: parent_id chỉ là cột thứ hai của một index nên không được tính (index phải bắt đầu bằng cột khóa ngoại).
-- Khóa ngoại ghép đúng (tenant_id, parent_id) nên không kéo theo TENANT_FOREIGN_KEY_NOT_COMPOSITE.
create table lint_bad.fk_without_index (
    id uuid primary key,
    tenant_id uuid not null,
    code varchar(30) not null,
    parent_id uuid not null,
    constraint fk_without_index_parent_fk
        foreign key (tenant_id, parent_id) references lint_bad.parent (tenant_id, id)
);
comment on table lint_bad.fk_without_index is 'Khóa ngoại thiếu index';
create index fk_without_index_code_parent_idx on lint_bad.fk_without_index (code, parent_id);
alter table lint_bad.fk_without_index enable row level security;
alter table lint_bad.fk_without_index force row level security;
create policy fk_without_index_tenant_isolation on lint_bad.fk_without_index
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- TENANT_FOREIGN_KEY_NOT_COMPOSITE: khóa ngoại một cột giữa hai bảng cùng có tenant_id, cùng schema. Kiểm tra tham chiếu
-- của PostgreSQL bỏ qua RLS nên dòng của tenant này trỏ được vào dòng của tenant khác. Có index nên không kéo theo luật khác.
create table lint_bad.tenant_fk_single_column (
    id uuid primary key,
    tenant_id uuid not null,
    parent_id uuid not null,
    constraint tenant_fk_single_column_parent_fk foreign key (parent_id) references lint_bad.parent (id)
);
comment on table lint_bad.tenant_fk_single_column is 'Khóa ngoại một cột giữa hai bảng tenant';
create index tenant_fk_single_column_parent_idx on lint_bad.tenant_fk_single_column (parent_id);
alter table lint_bad.tenant_fk_single_column enable row level security;
alter table lint_bad.tenant_fk_single_column force row level security;
create policy tenant_fk_single_column_tenant_isolation on lint_bad.tenant_fk_single_column
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- TENANT_FOREIGN_KEY_NOT_COMPOSITE: khóa ngoại hai cột có đủ tenant_id ở cả hai bên nhưng ghép chéo (tenant_id nguồn với
-- id đích, parent_id nguồn với tenant_id đích): có mặt tenant_id không đủ, phải ghép cặp tenant_id với tenant_id.
create table lint_bad.tenant_fk_wrong_pairing (
    id uuid primary key,
    tenant_id uuid not null,
    parent_id uuid not null,
    constraint tenant_fk_wrong_pairing_parent_fk
        foreign key (tenant_id, parent_id) references lint_bad.parent (id, tenant_id)
);
comment on table lint_bad.tenant_fk_wrong_pairing is 'Khóa ngoại hai cột ghép chéo tenant_id';
create index tenant_fk_wrong_pairing_parent_idx on lint_bad.tenant_fk_wrong_pairing (tenant_id, parent_id);
alter table lint_bad.tenant_fk_wrong_pairing enable row level security;
alter table lint_bad.tenant_fk_wrong_pairing force row level security;
create policy tenant_fk_wrong_pairing_tenant_isolation on lint_bad.tenant_fk_wrong_pairing
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Partition con: PostgreSQL không áp policy của bảng cha khi truy cập thẳng partition con, và default privileges vẫn cấp DML
-- cho mep_app trên partition, nên mỗi partition con phải tự bật RLS, FORCE và có policy chuẩn. Bảng cha hợp lệ đủ bộ;
-- bốn partition con thiếu lần lượt: tất cả (RLS_NOT_ENABLED + RLS_NOT_FORCED + TENANT_POLICY_MISSING), FORCE
-- (RLS_NOT_FORCED), policy (TENANT_POLICY_MISSING), và có thêm policy select mở toang (TENANT_POLICY_WEAKENED).
-- Partition con không cần comment (các luật khác chỉ xét bảng không phải partition con nên không báo gì ở đây).
create table lint_bad.part_parent (
    id uuid primary key,
    tenant_id uuid not null
) partition by hash (id);
comment on table lint_bad.part_parent is 'Bảng cha phân vùng hợp lệ của fixture';
alter table lint_bad.part_parent enable row level security;
alter table lint_bad.part_parent force row level security;
create policy part_parent_tenant_isolation on lint_bad.part_parent
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create table lint_bad.part_child_bare partition of lint_bad.part_parent
    for values with (modulus 4, remainder 0);

create table lint_bad.part_child_not_forced partition of lint_bad.part_parent
    for values with (modulus 4, remainder 1);
alter table lint_bad.part_child_not_forced enable row level security;
create policy part_child_not_forced_tenant_isolation on lint_bad.part_child_not_forced
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create table lint_bad.part_child_no_policy partition of lint_bad.part_parent
    for values with (modulus 4, remainder 2);
alter table lint_bad.part_child_no_policy enable row level security;
alter table lint_bad.part_child_no_policy force row level security;

create table lint_bad.part_child_extra_permissive partition of lint_bad.part_parent
    for values with (modulus 4, remainder 3);
alter table lint_bad.part_child_extra_permissive enable row level security;
alter table lint_bad.part_child_extra_permissive force row level security;
create policy part_child_extra_permissive_tenant_isolation on lint_bad.part_child_extra_permissive
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create policy part_child_extra_permissive_select_all on lint_bad.part_child_extra_permissive
    for select
    using (true);

-- ENUM_TYPE: kiểu enum của PostgreSQL (trạng thái phải dùng text + check).
create type lint_bad.doc_status as enum ('DRAFT', 'POSTED');

-- Hàm SECURITY DEFINER (ADR 0016). Chủ hợp lệ là mep_cross_tenant: mep_owner được SET ROLE sang nó (không thừa hưởng) nên
-- tạo hàm trong khối set role bên dưới, và role đó cần quyền create trên schema. Thân hàm dùng chuỗi trong dấu nháy đơn
-- (không dùng dollar-quote) vì trình chạy script tách câu lệnh theo dấu chấm phẩy.
grant usage, create on schema lint_bad to mep_cross_tenant;
set role mep_cross_tenant;

-- SECURITY_DEFINER_WITHOUT_SEARCH_PATH: chưa đặt search_path (các mặt khác hợp lệ).
create function lint_bad.definer_without_search_path() returns integer
    language sql security definer
    as 'select 1';
revoke all on function lint_bad.definer_without_search_path() from public;
grant execute on function lint_bad.definer_without_search_path() to mep_app;

-- SECURITY_DEFINER_WITHOUT_SEARCH_PATH: có search_path nhưng không phải pg_catalog, pg_temp (public cho người gọi chiếm chỗ).
create function lint_bad.definer_weak_search_path() returns integer
    language sql security definer set search_path = public
    as 'select 1';
revoke all on function lint_bad.definer_weak_search_path() from public;
grant execute on function lint_bad.definer_weak_search_path() to mep_app;

-- SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC: chưa thu quyền mặc định (proacl null nên PUBLIC còn execute).
create function lint_bad.definer_default_acl() returns integer
    language sql security definer set search_path = pg_catalog, pg_temp
    as 'select 1';

-- SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC: thu rồi lại cấp tường minh cho PUBLIC.
create function lint_bad.definer_granted_to_public() returns integer
    language sql security definer set search_path = pg_catalog, pg_temp
    as 'select 1';
revoke all on function lint_bad.definer_granted_to_public() from public;
grant execute on function lint_bad.definer_granted_to_public() to mep_app, public;

reset role;

-- SECURITY_DEFINER_WRONG_OWNER: chủ là mep_owner (vẫn chịu RLS), các mặt khác hợp lệ.
create function lint_bad.definer_wrong_owner() returns integer
    language sql security definer set search_path = pg_catalog, pg_temp
    as 'select 1';
revoke all on function lint_bad.definer_wrong_owner() from public;
grant execute on function lint_bad.definer_wrong_owner() to mep_app;

-- Sai cả ba luật cùng lúc: chủ mep_owner, không search_path, PUBLIC còn execute.
create function lint_bad.definer_everything_wrong() returns integer
    language sql security definer
    as 'select 1';

-- Hàm security invoker (mặc định) không bị ba luật trên dù không search_path và PUBLIC còn execute.
create function lint_bad.invoker_unprotected() returns integer
    language sql
    as 'select 1';

-- DOCUMENT_TABLE_WITHOUT_GUARD_TRIGGER: bảng chứng từ (đủ sáu cột của khung) mà trigger chặn xóa gắn after thay vì before,
-- trigger chặn sửa khi đã ghi sổ bị tắt, và thiếu hẳn trigger chặn lùi trạng thái: cả ba hàm đều bị báo.
create table lint_bad.doc_unguarded (
    id uuid primary key,
    tenant_id uuid not null,
    status text not null,
    doc_no varchar(30),
    doc_date date not null,
    retention_class varchar(4) not null,
    retention_until date,
    content_hash char(64),
    unique (tenant_id, id)
);
comment on table lint_bad.doc_unguarded is 'Bảng chứng từ thiếu trigger chặn';
alter table lint_bad.doc_unguarded enable row level security;
alter table lint_bad.doc_unguarded force row level security;
create policy doc_unguarded_tenant_isolation on lint_bad.doc_unguarded
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger doc_unguarded_forbid_delete after delete on lint_bad.doc_unguarded
    for each row execute function plt.forbid_delete_unless_draft();
create trigger doc_unguarded_forbid_change_when_posted before update on lint_bad.doc_unguarded
    for each row execute function plt.forbid_change_when_posted();
alter table lint_bad.doc_unguarded disable trigger doc_unguarded_forbid_change_when_posted;

-- DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER: dòng (khóa ngoại một – nhiều sang bảng chứng từ) không có trigger bảo vệ dòng.
create table lint_bad.doc_line_unguarded (
    id uuid primary key,
    tenant_id uuid not null,
    doc_id uuid not null,
    constraint doc_line_unguarded_doc_fk foreign key (tenant_id, doc_id) references lint_bad.doc_unguarded (tenant_id, id)
);
create index doc_line_unguarded_doc_idx on lint_bad.doc_line_unguarded (tenant_id, doc_id);
comment on table lint_bad.doc_line_unguarded is 'Dòng chứng từ thiếu trigger bảo vệ dòng';
alter table lint_bad.doc_line_unguarded enable row level security;
alter table lint_bad.doc_line_unguarded force row level security;
create policy doc_line_unguarded_tenant_isolation on lint_bad.doc_line_unguarded
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER: có trigger nhưng tham số đầu là bảng chứng từ khác, và không chặn insert.
create table lint_bad.doc_line_wrong_header (
    id uuid primary key,
    tenant_id uuid not null,
    doc_id uuid not null,
    constraint doc_line_wrong_header_doc_fk foreign key (tenant_id, doc_id) references lint_bad.doc_unguarded (tenant_id, id)
);
create index doc_line_wrong_header_doc_idx on lint_bad.doc_line_wrong_header (tenant_id, doc_id);
comment on table lint_bad.doc_line_wrong_header is 'Dòng chứng từ có trigger trỏ sai bảng chứng từ';
alter table lint_bad.doc_line_wrong_header enable row level security;
alter table lint_bad.doc_line_wrong_header force row level security;
create policy doc_line_wrong_header_tenant_isolation on lint_bad.doc_line_wrong_header
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger doc_line_wrong_header_forbid_change_when_header_posted
    before update or delete on lint_bad.doc_line_wrong_header
    for each row execute function plt.forbid_line_change_when_header_posted('lint_bad.other_document', 'doc_id');

-- Luật của view (ADR 0060). Mọi view ở đây đều nằm ngoài bi nên đều dính VIEW_OUTSIDE_BI; mỗi view sai thêm đúng một điều.
create view lint_bad.view_ok_but_misplaced with (security_invoker = true) as
    select tenant_id, id from lint_bad.doc_line_unguarded;
-- VIEW_WITHOUT_SECURITY_INVOKER
create view lint_bad.view_owner_rights as select tenant_id, id from lint_bad.doc_line_unguarded;
-- VIEW_WITHOUT_TENANT_ID
create view lint_bad.view_without_tenant with (security_invoker = true) as select id from lint_bad.doc_line_unguarded;
-- VIEW_GRANTED_TO_APP
create view lint_bad.view_for_app with (security_invoker = true) as select tenant_id, id from lint_bad.doc_line_unguarded;
grant select on lint_bad.view_for_app to mep_app;
-- MATERIALIZED_VIEW
create materialized view lint_bad.report_snapshot as select tenant_id, id from lint_bad.doc_line_unguarded with no data;
