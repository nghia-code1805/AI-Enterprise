-- Dãy số chứng từ: bộ đếm theo tenant + loại chứng từ + năm của ngày chứng từ (mục 9.4, 12.2) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Số chứng từ cấp lúc duyệt, dạng <mã loại>-<năm>-<6 chữ số> (ví dụ PXK-2026-000123), liên tục và không hở: bộ cấp số tăng
-- last_value bằng một câu insert … on conflict do update trong chính transaction duyệt. Dòng bộ đếm bị khóa tới khi transaction
-- kết thúc nên hai lần duyệt đồng thời của cùng (tenant, loại, năm) xếp hàng; duyệt lỗi và rollback thì last_value cũng lùi lại,
-- không để lỗ hổng. Dòng chỉ được tạo lúc cấp số đầu tiên của (tenant, loại, năm); không có dữ liệu mẫu để nạp.

create table plt.doc_sequence (
    id            uuid         primary key,         -- UUID v7 do ứng dụng sinh (Ids.newId), không default (ADR 0010)
    tenant_id     uuid         not null,
    document_type varchar(30)  not null,            -- mã loại chứng từ (DocumentEntity.documentType())
    doc_year      integer      not null,            -- năm của ngày chứng từ (không phải năm của ngày duyệt)
    last_value    bigint       not null,            -- số đã cấp gần nhất của dãy (>= 1)
    version       bigint       not null,
    created_at    timestamptz  not null,
    created_by    uuid         not null,
    updated_at    timestamptz  not null,
    updated_by    uuid         not null,
    constraint doc_sequence_doc_type_ck check (document_type ~ '^[A-Z][A-Z0-9_]{1,29}$'),
    constraint doc_sequence_year_ck check (doc_year between 1900 and 9999),
    constraint doc_sequence_last_value_ck check (last_value >= 1)
);

-- Khóa của dãy số; bắt đầu bằng tenant_id nên cũng là index tenant của RLS và là đích của "on conflict".
create unique index doc_sequence_key_uq on plt.doc_sequence (tenant_id, document_type, doc_year);

comment on table plt.doc_sequence is 'Bộ đếm số chứng từ theo tenant, loại chứng từ và năm của ngày chứng từ; tăng trong transaction duyệt nên số liên tục, không hở';
comment on column plt.doc_sequence.doc_year is 'Năm của ngày chứng từ, không phải năm của ngày duyệt';
comment on column plt.doc_sequence.last_value is 'Số đã cấp gần nhất của dãy; số kế tiếp là last_value + 1';

alter table plt.doc_sequence enable row level security;
alter table plt.doc_sequence force row level security;
create policy doc_sequence_tenant_isolation on plt.doc_sequence
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Xóa bộ đếm sẽ làm số chứng từ cấp lại từ đầu nên thu quyền xóa (truncate vốn không được cấp cho mep_app). Việc giữ last_value chỉ tăng
-- là của bộ cấp số (một câu insert … on conflict duy nhất); database không chặn một câu update tay giảm nó (mep_app có quyền update).
revoke delete, truncate on plt.doc_sequence from mep_app;
