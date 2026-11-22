-- Chỉ dùng cho test (nạp qua MepTestDatabaseConfiguration, không có trong JAR chạy thật): bảng dòng của chứng từ mẫu,
-- để kiểm đếm câu SQL (phát hiện N+1 khi nạp lười danh sách dòng) và quan hệ cha-con có tenant_id.
create table tst.sample_document_line (
    id uuid primary key,
    tenant_id uuid not null,
    document_id uuid not null references tst.sample_document (id),
    line_no integer not null,
    quantity numeric(19,4) not null,
    version bigint not null,
    created_at timestamptz not null,
    created_by uuid not null,
    updated_at timestamptz not null,
    updated_by uuid not null
);

comment on table tst.sample_document_line is 'Dòng của chứng từ mẫu trong test: mô phỏng bảng con có tenant_id, nạp lười từ chứng từ cha để kiểm đếm câu SQL (N+1)';

create index sample_document_line_tenant_idx on tst.sample_document_line (tenant_id);
create index sample_document_line_document_idx on tst.sample_document_line (document_id);

-- Row-Level Security (ADR 0004): FORCE để chủ bảng cũng chịu policy; biến phiên trống hoặc chưa đặt thì không thấy dòng nào.
alter table tst.sample_document_line enable row level security;
alter table tst.sample_document_line force row level security;
create policy sample_document_line_tenant_isolation on tst.sample_document_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
