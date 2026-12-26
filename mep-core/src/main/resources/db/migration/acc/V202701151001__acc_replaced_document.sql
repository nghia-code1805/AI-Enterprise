-- Chứng từ công nợ đã được chứng từ khác thay thế (đợt bổ sung lát 3b, ADR 0069 mục 4) — module accounting, schema acc.
-- Ghi cùng transaction với bút toán đảo của chứng từ cũ. Phiếu thu nêu chứng từ cũ, kể cả phiếu vào sổ sau, được khớp với chứng từ mới nhất.

create table acc.replaced_document (
    id             uuid         primary key,
    tenant_id      uuid         not null,
    doc_type       varchar(30)  not null,            -- loại chung của chứng từ cũ và chứng từ mới
    doc_id         uuid         not null,            -- chứng từ cũ
    replaced_by_id uuid         not null,            -- chứng từ thay nó
    created_at     timestamptz  not null,
    created_by     uuid         not null,
    constraint replaced_document_other_ck check (replaced_by_id <> doc_id)
);

create unique index replaced_document_uq on acc.replaced_document (tenant_id, doc_type, doc_id);
create unique index replaced_document_by_uq on acc.replaced_document (tenant_id, doc_type, replaced_by_id);

alter table acc.replaced_document enable row level security;
alter table acc.replaced_document force row level security;
create policy replaced_document_tenant_isolation on acc.replaced_document
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on acc.replaced_document from mep_app;
create trigger replaced_document_append_only before update or delete on acc.replaced_document
    for each row execute function plt.append_only();
create trigger replaced_document_forbid_truncate before truncate on acc.replaced_document
    for each statement execute function plt.append_only();

comment on table acc.replaced_document is 'Chứng từ công nợ cũ và chứng từ thay nó: tiền đã thu của chứng từ cũ đi theo chứng từ mới nhất (ADR 0069); chỉ thêm';
