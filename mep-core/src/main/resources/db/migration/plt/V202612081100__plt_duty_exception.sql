-- Ngoại lệ tách nhiệm (mục 10.3, ADR 0020) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Khi một lần giao vai trò (hoặc đổi quyền của vai trò) làm một người giữ cả hai phía của một cặp việc không được cùng một người
-- làm, hệ thống cảnh báo; người có quyền xác nhận ghi lý do và ngoại lệ được lưu ở đây để kiểm toán. Bảng chỉ thêm dòng
-- (occurred = approved_at, actor = approved_by), nên không có version, updated_*.

create table plt.duty_exception (
    id           uuid         primary key,         -- UUID v7 do ứng dụng sinh (Ids.newId), không default (ADR 0010)
    tenant_id    uuid         not null,
    user_id      uuid         not null,             -- người giữ cả hai phía của cặp
    user_role_id uuid         not null,             -- lần giao vai trò làm phát sinh cặp xung đột (plt.user_role); không khóa ngoại: ngoại lệ còn lại để kiểm toán khi lần giao bị thu hồi
    pair_code    varchar(60)  not null,             -- mã cặp việc, ví dụ SOD-PAYROLL
    reason       text         not null,             -- lý do người xác nhận ghi lại
    approved_by  uuid         not null,             -- người xác nhận (cần quyền platform.user-role:approve)
    approved_at  timestamptz  not null,             -- ứng dụng đặt theo Clock
    created_at   timestamptz  not null,
    created_by   uuid         not null,
    constraint duty_exception_user_fk foreign key (tenant_id, user_id) references plt.app_user (tenant_id, id)
);

-- Tra "người này đã được ngoại lệ cho cặp này chưa"; bắt đầu bằng (tenant_id, user_id) nên cũng là index của khóa ngoại và của RLS.
create index duty_exception_user_pair_idx on plt.duty_exception (tenant_id, user_id, pair_code);

comment on table plt.duty_exception is 'Ngoại lệ tách nhiệm đã được xác nhận (mục 10.3): người giữ cả hai phía của một cặp việc, lý do và người xác nhận; chỉ thêm dòng, không sửa, không xóa (ADR 0020)';
comment on column plt.duty_exception.user_role_id is 'Lần giao vai trò (plt.user_role) làm phát sinh cặp; ngoại lệ chỉ còn hiệu lực khi dòng này còn tồn tại';
comment on column plt.duty_exception.pair_code is 'Mã cặp việc xung đột (hằng của DutyPairs, ví dụ SOD-PAYROLL)';
comment on column plt.duty_exception.approved_by is 'Người xác nhận ngoại lệ (người dùng giữ quyền platform.user-role:approve)';

alter table plt.duty_exception enable row level security;
alter table plt.duty_exception force row level security;
create policy duty_exception_tenant_isolation on plt.duty_exception
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Bảng chỉ thêm dòng, hai lớp chặn như plt.audit_log: quyền (42501) và trigger (MEP03, kể cả truncate).
revoke truncate, update, delete on plt.duty_exception from mep_app;

create trigger duty_exception_append_only
    before update or delete on plt.duty_exception
    for each row execute function plt.append_only();

create trigger duty_exception_forbid_truncate
    before truncate on plt.duty_exception
    for each statement execute function plt.append_only();

-- Hai quyền mới cho quản lý vai trò và xác nhận ngoại lệ tách nhiệm.
insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'platform.role:cancel',       'platform', 'role',      'cancel',  false, 'Xóa vai trò chưa giao cho ai'),
    (gen_random_uuid(), 'platform.user-role:approve', 'platform', 'user-role', 'approve', true,  'Xác nhận ngoại lệ khi một người giữ cả hai phía của cặp việc cần tách nhiệm (Giám đốc)');
