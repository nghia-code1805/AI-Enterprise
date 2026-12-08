-- Luồng duyệt cấu hình được, lịch sử hành động của chứng từ, cài đặt tenant và ngoại lệ tách nhiệm của người duyệt
-- (mục 10.3 và 10.4, ADR 0022) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- document_event thay vai trò của plt.approval_step trong mục 10.4 và thêm hai loại dòng mà bảng đó không có (SUBMIT/RETURN/EDIT):
-- mỗi lần trình, trả về, duyệt và sửa chứng từ ghi người, thời điểm và ý kiến, đủ để quyết định ai không được duyệt (ADR 0022).

-- Lịch sử hành động của từng chứng từ. Chỉ thêm dòng. seq là thứ tự ghi trong tenant (các dòng của một transaction có cùng occurred_at nên
-- không dùng thời điểm để sắp thứ tự); không phải khóa chính và ứng dụng không gán nó.
create table plt.document_event (
    id            uuid         primary key,         -- UUID v7 do ứng dụng sinh (Ids.newId), không default (ADR 0010)
    tenant_id     uuid         not null,
    seq           bigint       generated always as identity,
    document_type varchar(30)  not null,            -- mã loại chứng từ (DocumentEntity.documentType())
    document_id   uuid         not null,            -- id chứng từ của module nguồn (không khóa ngoại chéo schema)
    action        text         not null check (action in ('EDIT', 'SUBMIT', 'RETURN', 'APPROVE')),
    level_no      integer      check (level_no >= 1), -- cấp duyệt của lần APPROVE; null với các hành động khác
    actor_id      uuid         not null,            -- người thực hiện (người dùng hệ thống với job)
    occurred_at   timestamptz  not null,            -- ứng dụng đặt theo Clock
    comment       varchar(500),                     -- ý kiến; 'SEPARATION_EXCEPTION' khi duyệt bằng ngoại lệ tách nhiệm
    constraint document_event_level_ck check ((action = 'APPROVE') = (level_no is not null))
);

-- Lịch sử một chứng từ theo thứ tự ghi; bắt đầu bằng tenant_id nên cũng là index tenant của RLS.
create index document_event_document_idx on plt.document_event (tenant_id, document_type, document_id, seq);

alter table plt.document_event enable row level security;
alter table plt.document_event force row level security;
create policy document_event_tenant_isolation on plt.document_event
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke truncate, update, delete on plt.document_event from mep_app;

create trigger document_event_append_only
    before update or delete on plt.document_event
    for each row execute function plt.append_only();

create trigger document_event_forbid_truncate
    before truncate on plt.document_event
    for each statement execute function plt.append_only();

-- Luồng duyệt của một loại chứng từ. Luồng áp dụng cho chứng từ là luồng active có priority cao nhất (rồi min_amount cao nhất) mà giá trị
-- chứng từ nằm trong [min_amount, max_amount); khoảng trống (null) là không giới hạn phía đó. Không luồng nào khớp thì dùng luồng một
-- cấp mặc định của khung (ADR 0022).
create table plt.approval_flow (
    id          uuid          primary key,
    tenant_id   uuid          not null,
    doc_type    varchar(30)   not null,
    name        varchar(100)  not null,
    min_amount  numeric(19,0) check (min_amount >= 0),
    max_amount  numeric(19,0) check (max_amount > 0),
    priority    integer       not null check (priority >= 0),
    active      boolean       not null,
    version     bigint        not null,
    created_at  timestamptz   not null,
    created_by  uuid          not null,
    updated_at  timestamptz   not null,
    updated_by  uuid          not null,
    constraint approval_flow_tenant_id_uq unique (tenant_id, id),          -- đích của khóa ngoại ghép từ approval_flow_level
    constraint approval_flow_name_uq unique (tenant_id, doc_type, name),
    constraint approval_flow_range_ck check (min_amount is null or max_amount is null or min_amount < max_amount),
    constraint approval_flow_doc_type_ck check (doc_type ~ '^[A-Z][A-Z0-9_]{1,29}$')
);

-- Cấp duyệt của luồng: người duyệt cấp n phải đang giữ vai trò role_id (phạm vi đơn vị của chứng từ).
create table plt.approval_flow_level (
    id          uuid         primary key,
    tenant_id   uuid         not null,
    flow_id     uuid         not null,
    level_no    integer      not null check (level_no >= 1),
    role_id     uuid         not null,
    version     bigint       not null,
    created_at  timestamptz  not null,
    created_by  uuid         not null,
    updated_at  timestamptz  not null,
    updated_by  uuid         not null,
    constraint approval_flow_level_flow_fk foreign key (tenant_id, flow_id) references plt.approval_flow (tenant_id, id),
    constraint approval_flow_level_role_fk foreign key (tenant_id, role_id) references plt.role (tenant_id, id)
);

-- Mỗi cấp một dòng; cũng là index của khóa ngoại flow_fk.
create unique index approval_flow_level_flow_level_uq on plt.approval_flow_level (tenant_id, flow_id, level_no);
create index approval_flow_level_role_idx on plt.approval_flow_level (tenant_id, role_id);

-- Cài đặt của từng tenant (khóa do code định nghĩa, ví dụ bật ngoại lệ tách nhiệm của Giám đốc).
create table plt.tenant_setting (
    id          uuid          primary key,
    tenant_id   uuid          not null,
    setting_key varchar(100)  not null,
    setting_value varchar(500) not null,
    version     bigint        not null,
    created_at  timestamptz   not null,
    created_by  uuid          not null,
    updated_at  timestamptz   not null,
    updated_by  uuid          not null,
    constraint tenant_setting_key_uq unique (tenant_id, setting_key)
);

-- Ngoại lệ tách nhiệm đã dùng để duyệt: chỉ thêm dòng, luôn lên báo cáo hậu kiểm. Dòng đánh dấu chứng từ đã được duyệt bằng ngoại lệ.
create table plt.separation_exception (
    id            uuid         primary key,
    tenant_id     uuid         not null,
    document_type varchar(30)  not null,
    document_id   uuid         not null,
    level_no      integer      not null check (level_no >= 1),
    approver_id   uuid         not null,            -- người duyệt bằng ngoại lệ (giữ quyền platform.separation-exception:approve)
    conflicts     varchar(100) not null,            -- các hành động xung đột, cách nhau dấu phẩy: EDIT, SUBMIT, RETURN, APPROVE
    reason        text         not null,
    approved_at   timestamptz  not null,
    created_at    timestamptz  not null,
    created_by    uuid         not null
);

-- Báo cáo hậu kiểm theo thời gian và tra chứng từ; bắt đầu bằng tenant_id nên cũng là index tenant của RLS.
create index separation_exception_approved_idx on plt.separation_exception (tenant_id, approved_at, id);
create index separation_exception_document_idx on plt.separation_exception (tenant_id, document_type, document_id);

alter table plt.separation_exception enable row level security;
alter table plt.separation_exception force row level security;
create policy separation_exception_tenant_isolation on plt.separation_exception
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke truncate, update, delete on plt.separation_exception from mep_app;

create trigger separation_exception_append_only
    before update or delete on plt.separation_exception
    for each row execute function plt.append_only();

create trigger separation_exception_forbid_truncate
    before truncate on plt.separation_exception
    for each statement execute function plt.append_only();

alter table plt.approval_flow enable row level security;
alter table plt.approval_flow force row level security;
create policy approval_flow_tenant_isolation on plt.approval_flow
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table plt.approval_flow_level enable row level security;
alter table plt.approval_flow_level force row level security;
create policy approval_flow_level_tenant_isolation on plt.approval_flow_level
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table plt.tenant_setting enable row level security;
alter table plt.tenant_setting force row level security;
create policy tenant_setting_tenant_isolation on plt.tenant_setting
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table plt.document_event is 'Lịch sử hành động của chứng từ (sửa, trình, trả về, duyệt) để quyết định ai không được duyệt; chỉ thêm dòng, không sửa, không xóa (ADR 0022)';
comment on column plt.document_event.seq is 'Thứ tự ghi trong tenant (identity); các dòng của một transaction có cùng occurred_at nên thứ tự lấy theo cột này';
comment on column plt.document_event.document_type is 'Mã loại chứng từ, khớp DocumentEntity.documentType()';
comment on column plt.document_event.document_id is 'Id chứng từ của module nguồn (không khóa ngoại chéo schema)';
comment on column plt.document_event.action is 'EDIT sửa chứng từ hoặc dòng của nó khi còn nháp; SUBMIT trình duyệt; RETURN trả về nháp; APPROVE duyệt một cấp';
comment on column plt.document_event.level_no is 'Cấp duyệt (từ 1) của lần APPROVE; null với hành động khác';
comment on column plt.document_event.actor_id is 'Người thực hiện: người dùng đăng nhập, hoặc người dùng hệ thống với job và handler outbox';
comment on column plt.document_event.occurred_at is 'Thời điểm theo bean Clock';
comment on column plt.document_event.comment is 'Ý kiến của người thao tác; SEPARATION_EXCEPTION khi lần duyệt dùng ngoại lệ tách nhiệm';
comment on table plt.approval_flow is 'Luồng duyệt của một loại chứng từ theo khoảng giá trị [min_amount, max_amount); luồng active có priority cao nhất mà giá trị chứng từ nằm trong khoảng được áp dụng (ADR 0022)';
comment on column plt.approval_flow.doc_type is 'Mã loại chứng từ, khớp DocumentEntity.documentType()';
comment on column plt.approval_flow.min_amount is 'Giá trị chứng từ tối thiểu (gồm), VND; null là không giới hạn dưới';
comment on column plt.approval_flow.max_amount is 'Giá trị chứng từ tối đa (không gồm), VND; null là không giới hạn trên';
comment on column plt.approval_flow.priority is 'Luồng priority cao hơn thắng khi nhiều luồng cùng khớp';
comment on column plt.approval_flow.active is 'Luồng ngưng dùng (false) không được chọn; luồng không bị xóa để giữ dấu vết';
comment on table plt.approval_flow_level is 'Cấp duyệt của luồng: người duyệt cấp level_no phải giữ vai trò role_id (ADR 0022)';
comment on column plt.approval_flow_level.role_id is 'Vai trò của tenant (plt.role) mà người duyệt cấp này phải đang giữ, ở phạm vi đơn vị của chứng từ';
comment on table plt.tenant_setting is 'Cài đặt của từng tenant; khóa do code định nghĩa (TenantSettingKey), giá trị là chuỗi';
comment on column plt.tenant_setting.setting_key is 'Khóa cài đặt, ví dụ separation.director-exception.enabled';
comment on table plt.separation_exception is 'Ngoại lệ tách nhiệm đã dùng để duyệt chứng từ (người duyệt đã sửa, trình hoặc trả về chứng từ); chỉ thêm dòng, luôn lên báo cáo hậu kiểm (ADR 0022)';
comment on column plt.separation_exception.level_no is 'Cấp duyệt mà lần duyệt bằng ngoại lệ này thuộc về';
comment on column plt.separation_exception.approver_id is 'Người duyệt bằng ngoại lệ, giữ quyền platform.separation-exception:approve';
comment on column plt.separation_exception.conflicts is 'Các hành động của người duyệt gây xung đột với chứng từ, cách nhau dấu phẩy';
comment on column plt.separation_exception.reason is 'Lý do người duyệt ghi lại, 10 đến 500 ký tự';
comment on column plt.separation_exception.approved_at is 'Thời điểm duyệt theo bean Clock';

-- Quyền mới (mục 10.4 và ADR 0022); cấu hình luồng, cài đặt tenant và dùng ngoại lệ là quyền nhạy cảm (đòi MFA, ADR 0023).
insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'platform.approval-flow:read',   'platform', 'approval-flow', 'read',   false, 'Xem luồng duyệt và hạn mức duyệt'),
    (gen_random_uuid(), 'platform.approval-flow:create', 'platform', 'approval-flow', 'create', true,  'Tạo luồng duyệt và hạn mức duyệt'),
    (gen_random_uuid(), 'platform.approval-flow:update', 'platform', 'approval-flow', 'update', true,  'Sửa hoặc ngưng luồng duyệt và hạn mức duyệt'),
    (gen_random_uuid(), 'platform.tenant-setting:read',   'platform', 'tenant-setting', 'read',   false, 'Xem cài đặt của doanh nghiệp'),
    (gen_random_uuid(), 'platform.tenant-setting:update', 'platform', 'tenant-setting', 'update', true,  'Đổi cài đặt của doanh nghiệp (bật ngoại lệ tách nhiệm của Giám đốc)'),
    (gen_random_uuid(), 'platform.separation-exception:read',    'platform', 'separation-exception', 'read',    false, 'Xem báo cáo hậu kiểm các chứng từ duyệt bằng ngoại lệ tách nhiệm'),
    (gen_random_uuid(), 'platform.separation-exception:approve', 'platform', 'separation-exception', 'approve', true,  'Duyệt chứng từ bằng ngoại lệ tách nhiệm khi người duyệt đã sửa, trình hoặc trả về chứng từ');
