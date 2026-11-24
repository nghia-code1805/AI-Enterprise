-- Phản hồi đã lưu theo khóa chống gửi trùng (header Idempotency-Key) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.

create table plt.idempotency_record (
    id                    uuid         primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id             uuid         not null,
    user_id               uuid         not null,          -- người dùng gửi request (sub của JWT); id của plt.app_user, không khóa ngoại
    idempotency_key       varchar(128) not null,          -- giá trị header Idempotency-Key, đã bỏ cặp nháy kép bao ngoài
    request_hash          varchar(64)  not null,          -- SHA-256 hex của phương thức, đường dẫn kèm query và body
    request_method        varchar(10)  not null,
    request_path          text         not null,          -- đường dẫn kèm query của request gốc
    response_status       integer      not null,
    response_content_type text,
    response_location     text,
    response_etag         text,
    response_body         bytea        not null,          -- thân phản hồi nguyên byte; rỗng thì là mảng 0 byte
    expires_at            timestamptz  not null,          -- quá hạn thì coi như chưa có
    version               bigint       not null,          -- khóa lạc quan (@Version)
    created_at            timestamptz  not null,          -- ứng dụng đặt theo Clock, không default now()
    created_by            uuid         not null,
    updated_at            timestamptz  not null,
    updated_by            uuid         not null
);

-- Mỗi (tenant, người dùng, khóa) chỉ một bản ghi. Index bắt đầu bằng tenant_id nên không cần idempotency_record_tenant_idx.
create unique index idempotency_record_key_uq on plt.idempotency_record (tenant_id, user_id, idempotency_key);

-- Cách ly tenant bằng Row-Level Security (ADR 0004, ADR 0011). FORCE để chủ bảng (mep_owner) cũng chịu policy;
-- biến phiên rỗng hoặc chưa đặt thì không thấy dòng nào. Biểu thức policy phải đúng nguyên văn (SchemaLintIT kiểm).
alter table plt.idempotency_record enable row level security;
alter table plt.idempotency_record force row level security;
create policy idempotency_record_tenant_isolation on plt.idempotency_record
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Bảng chép nguyên thân phản hồi của mọi POST (bản sao bóng của dữ liệu nghiệp vụ, kể cả dữ liệu nhạy cảm như lương):
-- role báo cáo không có lý do đọc nó, nên thu select ngay trong migration tạo bảng (docs/db/quy-uoc.md, mục Quyền).
-- mep_app giữ đủ DML để lưu, phát lại và xóa bản ghi quá hạn.
revoke select on plt.idempotency_record from mep_readonly;

comment on table plt.idempotency_record is 'Phản hồi 2xx đã lưu theo khóa chống gửi trùng (Idempotency-Key) của POST /api, giữ theo expires_at (mặc định 24 giờ) để phát lại khi client gửi lại cùng khóa; bản ghi quá hạn được coi như chưa có, job dọn làm ở M5 (ADR 0014)';
comment on column plt.idempotency_record.user_id is 'Người dùng gửi request; khóa chống gửi trùng có phạm vi (tenant, người dùng, khóa)';
comment on column plt.idempotency_record.idempotency_key is 'Giá trị header Idempotency-Key (1-128 ký tự), đã bỏ cặp nháy kép bao ngoài';
comment on column plt.idempotency_record.request_hash is 'SHA-256 hex của phương thức, đường dẫn kèm query và body; cùng khóa mà khác giá trị này thì từ chối 422';
comment on column plt.idempotency_record.response_body is 'Thân phản hồi nguyên byte để phát lại';
comment on column plt.idempotency_record.expires_at is 'Hết hạn giữ khóa; quá thời điểm này bản ghi được coi như chưa có';
