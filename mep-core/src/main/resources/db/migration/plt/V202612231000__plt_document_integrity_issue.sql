-- Kiểm toàn vẹn chứng từ đã ghi sổ (mục 12.2, ADR 0044) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Job document-integrity của worker tính lại SHA-256 nội dung của mọi chứng từ POSTED (DocumentEntity.contentForHash) và so với
-- content_hash đã lưu lúc ghi sổ. Mỗi lần lệch là một dòng ở đây; bảng chỉ thêm dòng, nên dấu vết sự cố không bị xóa cùng dữ liệu
-- bị sửa ngầm. Cùng chứng từ lệch cùng mã băm mới chỉ ghi một lần (chỉ mục duy nhất), job chạy lại không nhân đôi.

create table plt.document_integrity_issue (
    id             uuid         primary key,        -- UUID v7 do ứng dụng sinh (Ids.newId), không default (ADR 0010)
    tenant_id      uuid         not null,
    document_type  varchar(30)  not null,           -- mã loại chứng từ (DocumentEntity.documentType())
    document_id    uuid         not null,           -- id chứng từ của module nguồn (không khóa ngoại chéo schema)
    doc_no         varchar(30),                     -- số chứng từ lúc phát hiện, để người xem tìm được chứng từ
    stored_hash    char(64)     not null,           -- mã băm lưu lúc ghi sổ
    computed_hash  char(64)     not null,           -- mã băm tính lại từ dữ liệu hiện có
    detected_at    timestamptz  not null,           -- ứng dụng đặt theo Clock
    constraint document_integrity_issue_hash_ck check (stored_hash ~ '^[0-9a-f]{64}$' and computed_hash ~ '^[0-9a-f]{64}$')
);

-- Một chứng từ một dòng cho mỗi mã băm lệch; bắt đầu bằng tenant_id nên cũng là index tenant của RLS.
create unique index document_integrity_issue_uq
    on plt.document_integrity_issue (tenant_id, document_type, document_id, computed_hash);
create index document_integrity_issue_detected_idx on plt.document_integrity_issue (tenant_id, detected_at, id);

comment on table plt.document_integrity_issue is
    'Chứng từ đã ghi sổ có mã băm tính lại khác mã băm lưu lúc ghi sổ (dữ liệu bị sửa ngầm, mục 12.2, ADR 0044). Chỉ thêm dòng; do job document-integrity ghi';

alter table plt.document_integrity_issue enable row level security;
alter table plt.document_integrity_issue force row level security;
create policy document_integrity_issue_tenant_isolation on plt.document_integrity_issue
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke truncate, update, delete on plt.document_integrity_issue from mep_app;

create trigger document_integrity_issue_append_only
    before update or delete on plt.document_integrity_issue
    for each row execute function plt.append_only();

create trigger document_integrity_issue_forbid_truncate
    before truncate on plt.document_integrity_issue
    for each statement execute function plt.append_only();

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'platform.document-integrity:read', 'platform', 'document-integrity', 'read', false,
     'Xem chứng từ đã ghi sổ bị phát hiện sửa ngầm (mã băm lệch)');
