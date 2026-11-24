-- Nhật ký thay đổi (mục 9, ADR 0017) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Mỗi lần một thực thể gắn @AuditTrail được thêm, sửa hoặc xóa qua JPA, ứng dụng ghi MỘT dòng ở đây, trong cùng transaction với
-- thay đổi và trước khi commit (listener của Hibernate): rollback thì không có dòng, ghi dòng này lỗi thì commit thất bại.
-- Bảng chỉ thêm dòng (không version, không updated_*): occurred_at và actor_id đóng vai created_at và created_by của bảng
-- thường (ADR 0017, mục "Bảng chỉ thêm không có version/updated_*").

create table plt.audit_log (
    id          uuid         primary key,                 -- UUID v7 do ứng dụng sinh (Ids.newId), không default (ADR 0010)
    tenant_id   uuid         not null,
    occurred_at timestamptz  not null,                    -- ứng dụng đặt theo Clock lúc Hibernate báo thay đổi (không phải lúc commit)
    actor_id    uuid         not null,                    -- người dùng của phiên (TenantContext; SYSTEM_USER_ID cho job và handler outbox)
    actor_kind  text         not null check (actor_kind in ('USER', 'SERVICE', 'SYSTEM')),
    source      varchar(200),                             -- "HTTP <METHOD> <path>", "job:<tên>" hoặc "outbox:<handler>"; rỗng khi không có request hay job
    client_ip   inet,                                     -- request.getRemoteAddr(); rỗng với job
    trace_id    varchar(32),                              -- traceId của request hay job (MDC), để lần sang dòng log
    entity_type varchar(100) not null,                    -- <schema>.<bảng> của thực thể, ví dụ md.customer
    entity_id   uuid         not null,                    -- id của dòng đã đổi (bảng của module nguồn, không khóa ngoại)
    action      text         not null check (action in ('INSERT', 'UPDATE', 'DELETE')),
    changes     jsonb        not null                     -- {"thuộcTính":{"old":…,"new":…}}: INSERT chỉ new, DELETE chỉ old, UPDATE chỉ thuộc tính đổi
);

comment on table plt.audit_log is 'Nhật ký thay đổi (ai, lúc nào, từ đâu, giá trị cũ và mới) của dữ liệu chủ, chứng từ và quyền; chỉ thêm dòng, không sửa, không xóa (ADR 0017)';
comment on column plt.audit_log.occurred_at is 'Thời điểm Hibernate báo thay đổi, theo bean Clock';
comment on column plt.audit_log.actor_id is 'Người thực hiện: người dùng đăng nhập, hoặc người dùng hệ thống (00000000-0000-0000-0000-000000000000) với job và handler outbox';
comment on column plt.audit_log.actor_kind is 'Loại người thực hiện theo principal: USER (người dùng), SERVICE (client dịch vụ), SYSTEM (job, handler outbox)';
comment on column plt.audit_log.source is 'Nơi phát sinh: HTTP <METHOD> <path> (không kèm query), job:<tên job> hoặc outbox:<tên handler>';
comment on column plt.audit_log.client_ip is 'Địa chỉ máy gọi (request.getRemoteAddr()); header của proxy làm ở M6';
comment on column plt.audit_log.entity_type is 'Bảng của thực thể đã đổi, dạng <schema>.<bảng>';
comment on column plt.audit_log.entity_id is 'Khóa chính của dòng đã đổi';
comment on column plt.audit_log.changes is 'JSON khóa là tên thuộc tính Java: INSERT {"p":{"new":v}}, UPDATE {"p":{"old":a,"new":b}} chỉ thuộc tính đổi, DELETE {"p":{"old":v}}; không ghi tenantId (đã có cột tenant_id), version, createdAt/By, updatedAt/By và collection; BigDecimal là chuỗi';

-- Lịch sử một đối tượng theo thời gian; bắt đầu bằng tenant_id nên cũng là index theo tenant của luật RLS.
create index audit_log_entity_idx on plt.audit_log (tenant_id, entity_type, entity_id, occurred_at);

-- Cách ly tenant bằng Row-Level Security (ADR 0004, ADR 0011). Biểu thức policy phải đúng nguyên văn (SchemaLintIT kiểm).
alter table plt.audit_log enable row level security;
alter table plt.audit_log force row level security;
create policy audit_log_tenant_isolation on plt.audit_log
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Bảng chỉ thêm dòng, hai lớp chặn: quyền (lỗi 42501, sớm) và trigger (MEP03, vẫn chặn khi ai đó cấp lại quyền, kể cả mep_owner).
-- mep_readonly vẫn đọc được (báo cáo kiểm toán, chịu RLS như mọi bảng). Quyền insert và select của mep_app đến từ default privileges.
revoke truncate, update, delete on plt.audit_log from mep_app;

create trigger audit_log_append_only
    before update or delete on plt.audit_log
    for each row execute function plt.append_only();

-- truncate không đi qua trigger từng dòng và chủ bảng (mep_owner) có quyền này: không có trigger này thì xóa sạch được cả sổ.
create trigger audit_log_forbid_truncate
    before truncate on plt.audit_log
    for each statement execute function plt.append_only();
