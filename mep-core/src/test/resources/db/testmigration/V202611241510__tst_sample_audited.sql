-- Chỉ dùng cho test (nạp qua MepTestDatabaseConfiguration, không có trong JAR chạy thật): bảng mẫu có nhật ký thay đổi
-- (@AuditTrail) để kiểm plt.audit_log: đủ các kiểu giá trị mà nhật ký phải ghi (chuỗi, tiền numeric(19,0), boolean, ngày có thể null).
create table tst.sample_audited (
    id uuid primary key,
    tenant_id uuid not null,
    name varchar(50) not null,
    amount numeric(19,0) not null,
    active boolean not null,
    valid_from date,
    version bigint not null,
    created_at timestamptz not null,
    created_by uuid not null,
    updated_at timestamptz not null,
    updated_by uuid not null
);

comment on table tst.sample_audited is 'Bản ghi mẫu của test có nhật ký thay đổi (@AuditTrail): mô phỏng dữ liệu chủ để kiểm plt.audit_log';

create index sample_audited_tenant_idx on tst.sample_audited (tenant_id);

-- Row-Level Security (ADR 0004): FORCE để chủ bảng cũng chịu policy; biến phiên trống hoặc chưa đặt thì không thấy dòng nào.
alter table tst.sample_audited enable row level security;
alter table tst.sample_audited force row level security;
create policy sample_audited_tenant_isolation on tst.sample_audited
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
