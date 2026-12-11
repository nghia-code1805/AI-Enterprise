-- Nhập danh mục hàng loạt: lô nhập plt.import_batch và vùng tạm plt.import_row (ADR 0030, mục 11 đặc tả) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Tệp .xlsx hoặc .csv được nạp vào vùng tạm (import_row, mỗi dòng một bản ghi jsonb) chưa đụng dữ liệu thật; kiểm tra xong thì ghi
-- chính thức một lần (STAGED -> COMMITTED) hoặc hủy (STAGED -> CANCELLED). Vùng tạm chỉ giữ dòng khi lô còn STAGED: ghi hoặc hủy xong
-- thì xóa dòng (dữ liệu khách hàng, nhà cung cấp không nằm lại ở bảng tạm), lô giữ lại số đếm và mã băm để chặn nạp lại cùng tệp.

create table plt.import_batch (
    id            uuid         primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id     uuid         not null,
    kind          text         not null,          -- mã loại do ImportTarget khai (hiện CUSTOMER | SUPPLIER | ITEM | WAREHOUSE); thêm loại không cần migration
    file_name     varchar(255) not null,          -- tên tệp người dùng gửi (chỉ để hiển thị)
    file_format   text         not null,          -- CSV | XLSX
    content_hash  varchar(64)  not null,          -- SHA-256 (hex thường) của thân tệp: nạp lại cùng tệp thì từ chối
    status        text         not null,          -- STAGED | COMMITTED | CANCELLED
    total_rows    integer      not null,
    error_rows    integer      not null,          -- số dòng còn lỗi ở lần kiểm lúc nạp; > 0 thì chưa cho ghi (lỗi phát hiện lúc bấm ghi chỉ trả trong phản hồi, không lưu)
    committed_at  timestamptz,
    committed_by  uuid,
    version       bigint       not null,          -- khóa lạc quan (@Version)
    created_at    timestamptz  not null,          -- ứng dụng đặt theo Clock, không default now()
    created_by    uuid         not null,
    updated_at    timestamptz  not null,
    updated_by    uuid         not null,
    constraint import_batch_kind_ck check (kind ~ '^[A-Z][A-Z0-9_]{0,39}$'),
    constraint import_batch_format_ck check (file_format in ('CSV', 'XLSX')),
    constraint import_batch_status_ck check (status in ('STAGED', 'COMMITTED', 'CANCELLED')),
    constraint import_batch_hash_ck check (content_hash ~ '^[0-9a-f]{64}$'),
    constraint import_batch_rows_ck check (total_rows >= 1 and error_rows between 0 and total_rows),
    constraint import_batch_commit_ck check (
        (status = 'COMMITTED' and committed_at is not null and committed_by is not null and error_rows = 0)
        or (status <> 'COMMITTED' and committed_at is null and committed_by is null))
);

alter table plt.import_batch add constraint import_batch_tenant_id_uq unique (tenant_id, id);

-- Nạp lại cùng một tệp không tạo bản ghi trùng (mục 11.3): mỗi (tenant, loại, mã băm) chỉ một lô còn hiệu lực. Lô đã hủy thì nạp lại được.
create unique index import_batch_live_hash_uq
    on plt.import_batch (tenant_id, kind, content_hash)
    where status in ('STAGED', 'COMMITTED');
-- Danh sách của tenant, mới nhất trước; đếm lô đang mở để giới hạn.
create index import_batch_tenant_idx on plt.import_batch (tenant_id, created_at desc, id);
create index import_batch_open_idx on plt.import_batch (tenant_id) where status = 'STAGED';

comment on table plt.import_batch is 'Lô nhập danh mục hàng loạt (khách hàng, nhà cung cấp, mặt hàng, kho) từ tệp .xlsx hoặc .csv: STAGED (đã nạp vào vùng tạm, chưa ghi) -> COMMITTED (đã ghi chính thức) hoặc CANCELLED; mỗi tenant chỉ thấy lô của mình (RLS); ADR 0030';
comment on column plt.import_batch.content_hash is 'SHA-256 thân tệp; unique theo (tenant, loại) khi lô còn STAGED hoặc COMMITTED để nạp lại cùng tệp bị từ chối';
comment on column plt.import_batch.error_rows is 'Số dòng còn lỗi ở lần kiểm lúc nạp tệp; lô chỉ ghi được khi bằng 0. Lần ghi bị từ chối vì lỗi mới phát sinh thì rollback, không cập nhật cột này';

alter table plt.import_batch enable row level security;
alter table plt.import_batch force row level security;
create policy import_batch_tenant_isolation on plt.import_batch
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create table plt.import_row (
    id               uuid        primary key,
    tenant_id        uuid        not null,
    import_batch_id  uuid        not null,
    row_no           integer     not null,         -- số dòng trong tệp (tính từ 1, kể cả dòng tiêu đề), để người dùng tìm lại dòng lỗi
    cells            jsonb       not null,         -- {"tên cột": "giá trị"} theo mẫu của loại
    errors           jsonb,                        -- [{"column": "...", "message": "..."}] hoặc null khi dòng hợp lệ
    version          bigint      not null,
    created_at       timestamptz not null,
    created_by       uuid        not null,
    updated_at       timestamptz not null,
    updated_by       uuid        not null,
    constraint import_row_batch_fk foreign key (tenant_id, import_batch_id) references plt.import_batch (tenant_id, id),
    constraint import_row_no_ck check (row_no >= 2),
    constraint import_row_errors_ck check (errors is null or jsonb_typeof(errors) = 'array')
);

create unique index import_row_batch_no_uq on plt.import_row (tenant_id, import_batch_id, row_no);

comment on table plt.import_row is 'Vùng tạm của lô nhập: mỗi dòng dữ liệu của tệp là một bản ghi jsonb kèm lỗi theo dòng; chỉ có dòng khi lô còn STAGED, xóa khi lô được ghi hoặc hủy (ADR 0030)';

alter table plt.import_row enable row level security;
alter table plt.import_row force row level security;
create policy import_row_tenant_isolation on plt.import_row
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Quyền của chức năng nhập (ADR 0030). Ghi chính thức và hủy là hành động riêng với tải lên: người chỉ được tải lên xem được lỗi nhưng không ghi.
insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'platform.import-batch:read',   'platform', 'import-batch', 'read',   false, 'Xem lô nhập danh mục, tải mẫu và tệp lỗi'),
    (gen_random_uuid(), 'platform.import-batch:create', 'platform', 'import-batch', 'create', false, 'Tải tệp danh mục lên vùng tạm (kèm quyền tạo của loại danh mục)'),
    (gen_random_uuid(), 'platform.import-batch:post',   'platform', 'import-batch', 'post',   false, 'Ghi chính thức lô nhập danh mục (kèm quyền tạo của loại danh mục)'),
    (gen_random_uuid(), 'platform.import-batch:cancel', 'platform', 'import-batch', 'cancel', false, 'Hủy lô nhập danh mục chưa ghi');

-- Lô đã ghi là dấu vết chống nạp lại cùng tệp (mục 11.3): ứng dụng không xóa lô; vùng tạm thì xóa dòng khi ghi hoặc hủy lô.
revoke delete, truncate on plt.import_batch from mep_app;
