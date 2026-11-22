-- Fixture của SchemaLintIT, KHÔNG phải migration Flyway: test chạy file này trong một transaction rồi rollback.
-- Mỗi bảng vi phạm đúng một luật của SchemaLinter (tên bảng nói lên luật), các mặt khác đều hợp lệ, để chứng minh
-- bộ kiểm bắt được từng luật. Cố ý sai quy ước, đừng sửa cho "đúng".
create schema lint_bad;
create schema lint_bad_other;

-- Bảng đích cho khóa ngoại chéo schema (schema phụ này không được kiểm).
create table lint_bad_other.target (
    id uuid primary key
);

-- Bảng cha hợp lệ, làm đích cho khóa ngoại cùng schema.
create table lint_bad.parent (
    id uuid primary key,
    tenant_id uuid not null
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

-- TENANT_ID_NOT_UUID_NOT_NULL: tenant_id kiểu text (policy so sánh text với text để tạo được bảng).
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
create table lint_bad.fk_without_index (
    id uuid primary key,
    tenant_id uuid not null,
    code varchar(30) not null,
    parent_id uuid not null references lint_bad.parent (id)
);
comment on table lint_bad.fk_without_index is 'Khóa ngoại thiếu index';
create index fk_without_index_code_parent_idx on lint_bad.fk_without_index (code, parent_id);
alter table lint_bad.fk_without_index enable row level security;
alter table lint_bad.fk_without_index force row level security;
create policy fk_without_index_tenant_isolation on lint_bad.fk_without_index
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- ENUM_TYPE: kiểu enum của PostgreSQL (trạng thái phải dùng text + check).
create type lint_bad.doc_status as enum ('DRAFT', 'POSTED');
