-- Việc tích hợp với hệ thống ngoài và kết quả gateway ghi về (ADR 0049, thiết kế GĐ 2 mục 7) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Module nghiệp vụ tạo việc trong transaction của chứng từ (cổng IntegrationJobs). Job integration-dispatch của worker gửi việc sang
-- integration-gateway (HTTP ngoài transaction). Gateway trả kết quả bằng token dịch vụ KHÔNG có tenant, nên kết quả vào bảng qua hàm
-- SECURITY DEFINER tự tra tenant theo mã việc; job integration-results áp kết quả trong phạm vi tenant.

create table plt.integration_job (
    id               uuid         primary key,        -- UUID v7 do ứng dụng sinh; cũng là khóa idempotency gửi sang gateway
    tenant_id        uuid         not null,
    job_type         varchar(40)  not null,           -- loại việc, ví dụ EINVOICE_ISSUE
    source_doc_type  varchar(30)  not null,           -- loại chứng từ nguồn (DocumentEntity.documentType())
    source_doc_id    uuid         not null,           -- id chứng từ của module nguồn (không khóa ngoại chéo schema)
    payload          jsonb        not null,           -- nội dung gửi đi, tự đủ: gateway không đọc ngược dữ liệu của lõi
    status           text         not null,           -- PENDING | SENDING | SENT | SUCCEEDED | FAILED
    attempts         integer      not null,           -- số lần đã gửi sang gateway kể từ lần đặt lại gần nhất
    next_attempt_at  timestamptz  not null,           -- PENDING: lúc sớm nhất được gửi; SENDING: quá mốc này thì coi như kẹt, gửi lại
    last_error       varchar(500),                    -- lỗi gần nhất, không chứa SQL
    version          bigint       not null,
    created_at       timestamptz  not null,
    created_by       uuid         not null,
    updated_at       timestamptz  not null,
    updated_by       uuid         not null,
    constraint integration_job_status_ck check (status in ('PENDING', 'SENDING', 'SENT', 'SUCCEEDED', 'FAILED')),
    constraint integration_job_type_ck check (job_type ~ '^[A-Z][A-Z0-9_]*$'),
    constraint integration_job_attempts_ck check (attempts >= 0),
    constraint integration_job_tenant_id_uq unique (tenant_id, id)
);

-- Mỗi chứng từ tối đa một việc chưa xong của một loại: hai lần gửi lại đồng thời không thành hai hóa đơn.
create unique index integration_job_open_uq on plt.integration_job (tenant_id, job_type, source_doc_id)
    where status in ('PENDING', 'SENDING', 'SENT');
create index integration_job_due_idx on plt.integration_job (tenant_id, next_attempt_at, id) where status in ('PENDING', 'SENDING');
create index integration_job_source_idx on plt.integration_job (tenant_id, source_doc_type, source_doc_id);
create index integration_job_created_idx on plt.integration_job (tenant_id, created_at desc, id);

comment on table plt.integration_job is 'Việc gửi sang hệ thống ngoài qua integration-gateway (hóa đơn điện tử, …; ADR 0049): module nghiệp vụ tạo cùng transaction với chứng từ, job integration-dispatch gửi, job integration-results áp kết quả';
comment on column plt.integration_job.id is 'Khóa idempotency gửi sang gateway: gửi lại cùng id thì gateway không làm hai lần';
comment on column plt.integration_job.status is 'PENDING chờ gửi; SENDING đang gọi gateway; SENT gateway đã nhận, chờ kết quả; SUCCEEDED/FAILED đã áp kết quả. FAILED mà không có dòng integration_result là không gửi tới được gateway: gửi lại dùng đúng việc này';

alter table plt.integration_job enable row level security;
alter table plt.integration_job force row level security;
create policy integration_job_tenant_isolation on plt.integration_job
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Việc là dấu vết đã gửi gì ra ngoài: không xóa, không sửa nội dung.
revoke update, delete, truncate on plt.integration_job from mep_app;
grant update (status, attempts, next_attempt_at, last_error, version, updated_at, updated_by) on plt.integration_job to mep_app;

create table plt.integration_result (
    id            uuid         primary key,
    tenant_id     uuid         not null,
    job_id        uuid         not null,
    outcome       text         not null,              -- SUCCEEDED | FAILED (hệ thống ngoài từ chối dứt khoát)
    error         varchar(500),                       -- lý do từ chối, chỉ khi FAILED
    data          jsonb,                              -- số liệu kết quả theo loại việc, ví dụ số và ngày hóa đơn điện tử
    document      bytea,                              -- tệp kèm theo (XML hóa đơn), tối đa 2 MiB
    sha256        char(64),                           -- SHA-256 của document
    received_from varchar(100) not null,              -- client dịch vụ (azp) đã gửi
    received_at   timestamptz  not null,
    applied_at    timestamptz,                        -- lúc áp xong vào chứng từ; null: chưa áp
    constraint integration_result_outcome_ck check (outcome in ('SUCCEEDED', 'FAILED')),
    constraint integration_result_document_ck check (
        (document is null) = (sha256 is null) and (document is null or octet_length(document) <= 2097152)),
    constraint integration_result_sha256_ck check (sha256 ~ '^[0-9a-f]{64}$'),
    constraint integration_result_job_fk foreign key (tenant_id, job_id) references plt.integration_job (tenant_id, id)
);

-- Mỗi việc một kết quả cuối: gateway gửi lại là không làm gì.
create unique index integration_result_job_uq on plt.integration_result (tenant_id, job_id);
create index integration_result_unapplied_idx on plt.integration_result (tenant_id, received_at, id) where applied_at is null;

comment on table plt.integration_result is 'Kết quả cuối của một việc tích hợp do gateway ghi về qua plt.accept_integration_result (ADR 0049): mỗi việc một dòng, chỉ thêm, trừ cột applied_at';

alter table plt.integration_result enable row level security;
alter table plt.integration_result force row level security;
create policy integration_result_tenant_isolation on plt.integration_result
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Ứng dụng chỉ đọc và đánh dấu đã áp; dòng mới chỉ vào qua hàm bên dưới.
revoke insert, update, delete, truncate on plt.integration_result from mep_app;
grant update (applied_at) on plt.integration_result to mep_app;

-- mep_cross_tenant bỏ qua RLS: chỉ cấp đúng thứ hàm bên dưới cần.
grant select (id, tenant_id) on plt.integration_job to mep_cross_tenant;
grant select (id, job_id), insert on plt.integration_result to mep_cross_tenant;

set role mep_cross_tenant;

-- Nhận kết quả của một việc: tự tra tenant theo mã việc. Trả id của dòng kết quả (dòng đã có khi gateway gửi lại: kết quả đầu tiên
-- thắng), null khi không có việc. Từ chối khi app.tenant_id đã đặt: đường này chỉ của client dịch vụ, lớp thứ hai sau
-- @PreAuthorize và kiểm ServiceClient ở service.
create function plt.accept_integration_result(p_id uuid, p_job_id uuid, p_outcome text, p_error text, p_data jsonb,
                                              p_document bytea, p_sha256 text, p_from text, p_now timestamptz)
    returns uuid
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
declare
    v_tenant uuid;
    v_result uuid;
begin
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ client dịch vụ (ngoài phạm vi tenant) được ghi kết quả tích hợp' using errcode = '42501';
    end if;
    select j.tenant_id into v_tenant from plt.integration_job j where j.id = p_job_id;
    if not found then
        return null;
    end if;
    insert into plt.integration_result (id, tenant_id, job_id, outcome, error, data, document, sha256, received_from, received_at)
    values (p_id, v_tenant, p_job_id, p_outcome, p_error, p_data, p_document, p_sha256, p_from, p_now)
    on conflict do nothing;
    select r.id into v_result from plt.integration_result r where r.job_id = p_job_id;
    return v_result;
end
$function$;

revoke all on function plt.accept_integration_result(uuid, uuid, text, text, jsonb, bytea, text, text, timestamptz) from public;
grant execute on function plt.accept_integration_result(uuid, uuid, text, text, jsonb, bytea, text, text, timestamptz) to mep_app;
comment on function plt.accept_integration_result(uuid, uuid, text, text, jsonb, bytea, text, text, timestamptz) is 'Ghi kết quả của một việc tích hợp do gateway gửi về (ADR 0049): tự tra tenant theo mã việc, mỗi việc một kết quả; trả id dòng kết quả, null khi không có việc; từ chối khi app.tenant_id đã đặt';

reset role;
