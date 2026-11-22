-- Chỉ dùng cho test: gắn ba hàm trigger dùng chung của plt (V202611221320) vào bảng mẫu để kiểm hành vi trên PostgreSQL thật.

-- Chứng từ mẫu: chỉ nháp mới xóa được; đã ghi sổ thì không sửa được (chuyển APPROVED sang POSTED vẫn cho phép).
create trigger sample_document_forbid_delete
    before delete on tst.sample_document
    for each row execute function plt.forbid_delete_unless_draft();

create trigger sample_document_forbid_change_when_posted
    before update on tst.sample_document
    for each row execute function plt.forbid_change_when_posted();

-- Bảng chỉ thêm dòng mẫu (kiểu nhật ký): insert được, update và delete bị chặn.
create table tst.sample_log (
    id uuid primary key,
    tenant_id uuid not null,
    message text not null,
    created_at timestamptz not null
);

comment on table tst.sample_log is 'Nhật ký mẫu của test: mô phỏng bảng chỉ thêm dòng, không sửa, không xóa';
comment on column tst.sample_log.id is 'Khóa chính (UUID)';
comment on column tst.sample_log.tenant_id is 'Tenant sở hữu dòng, cách ly bằng Row-Level Security';
comment on column tst.sample_log.message is 'Nội dung dòng nhật ký';
comment on column tst.sample_log.created_at is 'Thời điểm ghi dòng';

create index sample_log_tenant_idx on tst.sample_log (tenant_id);

alter table tst.sample_log enable row level security;
alter table tst.sample_log force row level security;
create policy sample_log_tenant_isolation on tst.sample_log
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger sample_log_append_only
    before update or delete on tst.sample_log
    for each row execute function plt.append_only();
