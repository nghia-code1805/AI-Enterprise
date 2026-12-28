-- Mục lục chứng từ (ADR 0073) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Một dòng cho mỗi chứng từ của mọi module, do khung chứng từ ghi cùng transaction với chứng từ. Chỉ để tra cứu (hàng chờ duyệt, chứng từ
-- của tôi, số của chứng từ liên quan): không nghiệp vụ nào quyết định theo bảng này. Migration không nạp chứng từ cũ được vì FORCE RLS áp cả
-- mep_owner và bảng nguồn nằm ở schema khác: việc document-index-check của worker nạp ở lần chạy đầu và so lại mỗi đêm.

create table plt.document_index (
    id                       uuid          primary key,        -- chính là id của chứng từ (UUID v7, không trùng giữa các loại)
    tenant_id                uuid          not null,
    document_type            varchar(30)   not null,           -- DocumentEntity.documentType()
    org_unit_id              uuid          not null,
    doc_date                 date          not null,
    doc_no                   varchar(30),                      -- null khi chưa duyệt
    status                   text          not null,           -- DRAFT | PENDING_APPROVAL | APPROVED | POSTED
    summary                  varchar(500),                     -- diễn giải ngắn
    party_kind               varchar(20),                      -- CUSTOMER | SUPPLIER | EMPLOYEE | ITEM
    party_id                 uuid,
    amount                   numeric(19,0),                    -- giá trị để chọn luồng; luôn null với tiền lương (TK-213)
    separation_level         varchar(20)   not null,           -- SeparationLevel: FULL | WORKFLOW | CREATOR
    extra_levels             integer       not null,
    approval_flow_type       varchar(30)   not null,
    requires_configured_flow boolean       not null,
    submitted_by             uuid,                             -- lần trình gần nhất; null khi không chờ duyệt
    submitted_at             timestamptz,
    doc_version              bigint        not null,           -- version của chứng từ lúc ghi dòng này: không ghi đè bản mới bằng bản cũ
    created_by               uuid          not null,           -- người lập chứng từ
    updated_at               timestamptz   not null,           -- lần sửa gần nhất của chứng từ
    constraint document_index_status_ck check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    constraint document_index_party_ck check ((party_kind is null) = (party_id is null)),
    constraint document_index_submitted_ck check ((submitted_by is null) = (submitted_at is null))
);

create index document_index_type_idx on plt.document_index (tenant_id, document_type, id);
create index document_index_pending_idx on plt.document_index (tenant_id, submitted_at, id) where status = 'PENDING_APPROVAL';
create index document_index_mine_idx on plt.document_index (tenant_id, created_by, status, updated_at);

comment on table plt.document_index is
    'Mục lục chứng từ của mọi module (ADR 0073): chỉ để tra cứu, không nghiệp vụ nào quyết định theo bảng này. Khung chứng từ ghi cùng transaction; việc document-index-check so lại mỗi đêm';

alter table plt.document_index enable row level security;
alter table plt.document_index force row level security;
create policy document_index_tenant_isolation on plt.document_index
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke truncate on plt.document_index from mep_app;
revoke select on plt.document_index from mep_readonly;
