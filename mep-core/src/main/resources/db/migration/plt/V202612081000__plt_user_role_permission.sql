-- Người dùng, vai trò, quyền và giao vai trò theo đơn vị (mục 10.1, ADR 0020) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- permission là bảng global (danh mục quyền do code định nghĩa); app_user, role, role_permission, user_role thuộc từng tenant, RLS đủ bộ.
-- Keycloak chỉ xác thực (ADR 0013): app_user.id là claim sub của tài khoản; vai trò và quyền nằm ở đây.

-- global: danh mục quyền do code định nghĩa (@PreAuthorize), dùng chung mọi tenant; thêm quyền mới bằng migration, mep_app chỉ đọc
create table plt.permission (
    id          uuid         primary key,         -- UUID do migration sinh; ứng dụng tra theo code
    code        varchar(100) not null,            -- <module>.<chức năng>:<hành động>, ví dụ sales.order:approve
    module      varchar(30)  not null,            -- gói module: sales, accounting, platform…
    feature     varchar(60)  not null,            -- chức năng, kebab-case: order, supplier-bank-account
    action      varchar(20)  not null check (action in ('read', 'create', 'update', 'approve', 'cancel', 'export', 'post', 'reopen')),
    sensitive   boolean      not null,            -- quyền nhạy cảm (lương, giá vốn, tài khoản ngân hàng, tham số pháp lý, mở lại kỳ): báo cáo rà soát và đòi MFA
    description text         not null,            -- mô tả tiếng Việt cho màn giao vai trò
    constraint permission_code_uq unique (code),
    constraint permission_code_format check (code = module || '.' || feature || ':' || action),
    constraint permission_code_pattern check (code ~ '^[a-z]+\.[a-z]+(-[a-z]+)*:[a-z]+$')
);

comment on table plt.permission is 'global: danh mục quyền (chức năng × hành động) do code định nghĩa, dùng chung mọi tenant; ghi bằng migration, ứng dụng chỉ đọc (ADR 0020)';
comment on column plt.permission.code is 'Mã quyền <module>.<chức năng>:<hành động>, khớp @PreAuthorize(hasAuthority(...)) của service';
comment on column plt.permission.module is 'Module sở hữu chức năng (tên gói vn.mep.<module>)';
comment on column plt.permission.feature is 'Chức năng, chữ thường, các từ nối bằng gạch ngang';
comment on column plt.permission.action is 'Một trong tám hành động: read, create, update, approve, cancel, export, post, reopen';
comment on column plt.permission.sensitive is 'true: quyền nhạy cảm, tách riêng khi giao vai trò, đưa vào báo cáo rà soát và sẽ đòi đăng nhập hai lớp';
comment on column plt.permission.description is 'Mô tả ngắn cho người giao vai trò';

-- Ứng dụng không bao giờ ghi danh mục: thêm hay sửa quyền là việc của migration (mep_owner).
revoke insert, update, delete, truncate on plt.permission from mep_app;

-- Người dùng ở lõi: hồ sơ của tài khoản Keycloak. Tài khoản chưa có dòng ở đây hoặc ở trạng thái DISABLED thì không có quyền nào.
create table plt.app_user (
    id           uuid         primary key,        -- bằng claim sub của tài khoản Keycloak, không sinh mới
    tenant_id    uuid         not null,
    display_name varchar(200) not null,
    status       text         not null check (status in ('ACTIVE', 'DISABLED')),
    version      bigint       not null,
    created_at   timestamptz  not null,
    created_by   uuid         not null,
    updated_at   timestamptz  not null,
    updated_by   uuid         not null,
    constraint app_user_tenant_id_uq unique (tenant_id, id)   -- đích của khóa ngoại ghép từ user_role
);

create table plt.role (
    id          uuid         primary key,         -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id   uuid         not null,
    name        varchar(100) not null,
    description text,
    version     bigint       not null,
    created_at  timestamptz  not null,
    created_by  uuid         not null,
    updated_at  timestamptz  not null,
    updated_by  uuid         not null,
    constraint role_tenant_id_uq unique (tenant_id, id),       -- đích của khóa ngoại ghép
    constraint role_tenant_name_uq unique (tenant_id, name)    -- tên vai trò không trùng trong một tenant
);

create table plt.role_permission (
    id            uuid        primary key,
    tenant_id     uuid        not null,
    role_id       uuid        not null,
    permission_id uuid        not null,           -- id của plt.permission (bảng global nên khóa ngoại một cột)
    version       bigint      not null,
    created_at    timestamptz not null,
    created_by    uuid        not null,
    updated_at    timestamptz not null,
    updated_by    uuid        not null,
    constraint role_permission_role_fk foreign key (tenant_id, role_id) references plt.role (tenant_id, id),
    constraint role_permission_permission_fk foreign key (permission_id) references plt.permission (id)
);

-- Một quyền chỉ gắn một lần vào một vai trò; cũng là index của khóa ngoại role_fk.
create unique index role_permission_role_permission_uq on plt.role_permission (tenant_id, role_id, permission_id);
create index role_permission_permission_idx on plt.role_permission (permission_id);

create table plt.user_role (
    id          uuid        primary key,
    tenant_id   uuid        not null,
    user_id     uuid        not null,
    role_id     uuid        not null,
    org_unit_id uuid,                              -- id của md.org_unit (không khóa ngoại chéo schema); null = áp cho toàn tenant
    version     bigint      not null,
    created_at  timestamptz not null,
    created_by  uuid        not null,
    updated_at  timestamptz not null,
    updated_by  uuid        not null,
    constraint user_role_user_fk foreign key (tenant_id, user_id) references plt.app_user (tenant_id, id),
    constraint user_role_role_fk foreign key (tenant_id, role_id) references plt.role (tenant_id, id)
);

-- Một lần giao vai trò cho một người ở một phạm vi chỉ có một dòng; nulls not distinct để hai dòng "toàn tenant" cũng bị coi là trùng.
-- Bắt đầu bằng (tenant_id, user_id) nên cũng là index của khóa ngoại user_fk và là index tenant của RLS.
create unique index user_role_user_role_scope_uq on plt.user_role (tenant_id, user_id, role_id, org_unit_id) nulls not distinct;
create index user_role_role_idx on plt.user_role (tenant_id, role_id);

comment on table plt.app_user is 'Người dùng ở lõi: hồ sơ của tài khoản Keycloak (id là claim sub). Không có dòng hoặc DISABLED thì không có quyền nào (ADR 0020)';
comment on column plt.app_user.id is 'Claim sub của tài khoản Keycloak; không sinh mới';
comment on column plt.app_user.status is 'ACTIVE | DISABLED; DISABLED chặn quyền ở lõi trong vòng thời gian giữ cache quyền, sớm hơn hiệu lực khóa tài khoản ở Keycloak';
comment on table plt.role is 'Vai trò do doanh nghiệp tự cấu hình: một tập quyền (mục 10.1)';
comment on table plt.role_permission is 'Quyền thuộc một vai trò của tenant';
comment on column plt.role_permission.permission_id is 'id của plt.permission (bảng global)';
comment on table plt.user_role is 'Lần giao vai trò cho người dùng, kèm phạm vi dữ liệu (mục 10.1); một người có nhiều vai trò, một vai trò có thể giao nhiều lần ở các đơn vị khác nhau';
comment on column plt.user_role.org_unit_id is 'id của md.org_unit (pháp nhân, chi nhánh, kho, phân xưởng) mà lần giao có hiệu lực; null = toàn tenant. Chỉ thu hẹp dữ liệu, không mở thêm quyền';

-- Cách ly tenant bằng Row-Level Security (ADR 0004, ADR 0011). Biểu thức policy phải đúng nguyên văn (SchemaLintIT kiểm).
-- Mỗi bảng có index bắt đầu bằng tenant_id (unique (tenant_id, …)) nên không thêm index theo tenant riêng.
alter table plt.app_user enable row level security;
alter table plt.app_user force row level security;
create policy app_user_tenant_isolation on plt.app_user
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table plt.role enable row level security;
alter table plt.role force row level security;
create policy role_tenant_isolation on plt.role
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table plt.role_permission enable row level security;
alter table plt.role_permission force row level security;
create policy role_permission_tenant_isolation on plt.role_permission
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table plt.user_role enable row level security;
alter table plt.user_role force row level security;
create policy user_role_tenant_isolation on plt.user_role
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Danh mục quyền ban đầu: quyền quản trị người dùng và vai trò, các mã mà dữ liệu dev đang dùng, và các quyền nhạy cảm của mục 10.1.
-- Quyền của từng module nghiệp vụ thêm vào cùng migration của chức năng đó.
insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'platform.user:read',    'platform', 'user',      'read',   false, 'Xem danh sách và hồ sơ người dùng của doanh nghiệp'),
    (gen_random_uuid(), 'platform.user:create',  'platform', 'user',      'create', false, 'Thêm người dùng vào doanh nghiệp'),
    (gen_random_uuid(), 'platform.user:update',  'platform', 'user',      'update', false, 'Sửa hồ sơ, vô hiệu hóa hoặc kích hoạt lại người dùng'),
    (gen_random_uuid(), 'platform.role:read',    'platform', 'role',      'read',   false, 'Xem vai trò và quyền của vai trò'),
    (gen_random_uuid(), 'platform.role:create',  'platform', 'role',      'create', false, 'Tạo vai trò mới'),
    (gen_random_uuid(), 'platform.role:update',  'platform', 'role',      'update', false, 'Sửa tên, tập quyền của vai trò'),
    (gen_random_uuid(), 'platform.user-role:read',   'platform', 'user-role', 'read',   false, 'Xem người dùng đang giữ vai trò nào, ở phạm vi nào'),
    (gen_random_uuid(), 'platform.user-role:create', 'platform', 'user-role', 'create', false, 'Giao vai trò cho người dùng theo phạm vi đơn vị'),
    (gen_random_uuid(), 'platform.user-role:cancel', 'platform', 'user-role', 'cancel', false, 'Thu hồi một lần giao vai trò'),
    (gen_random_uuid(), 'platform.legal-param:read',   'platform', 'legal-param', 'read',   false, 'Xem tham số pháp lý'),
    (gen_random_uuid(), 'platform.legal-param:update', 'platform', 'legal-param', 'update', true,  'Sửa tham số pháp lý (thuế suất, tỷ lệ bảo hiểm, giảm trừ…)'),
    (gen_random_uuid(), 'sales.quote:create',    'sales', 'quote', 'create',  false, 'Lập báo giá'),
    (gen_random_uuid(), 'sales.order:read',      'sales', 'order', 'read',    false, 'Xem đơn bán'),
    (gen_random_uuid(), 'sales.order:create',    'sales', 'order', 'create',  false, 'Lập đơn bán'),
    (gen_random_uuid(), 'sales.order:approve',   'sales', 'order', 'approve', false, 'Duyệt đơn bán'),
    (gen_random_uuid(), 'accounting.journal:read',    'accounting', 'journal', 'read',    false, 'Xem phiếu kế toán'),
    (gen_random_uuid(), 'accounting.journal:create',  'accounting', 'journal', 'create',  false, 'Lập phiếu kế toán'),
    (gen_random_uuid(), 'accounting.journal:approve', 'accounting', 'journal', 'approve', false, 'Duyệt bút toán thủ công'),
    (gen_random_uuid(), 'accounting.period:approve',  'accounting', 'period',  'approve', false, 'Khóa kỳ kế toán'),
    (gen_random_uuid(), 'accounting.period:reopen',   'accounting', 'period',  'reopen',  true,  'Mở lại kỳ đã khóa (bắt buộc ghi lý do)'),
    (gen_random_uuid(), 'hr.salary:read',             'hr',         'salary',  'read',    true,  'Xem lương'),
    (gen_random_uuid(), 'inventory.cost:read',        'inventory',  'cost',    'read',    true,  'Xem giá vốn'),
    (gen_random_uuid(), 'purchasing.price:read',      'purchasing', 'price',   'read',    true,  'Xem giá mua'),
    (gen_random_uuid(), 'masterdata.supplier-bank-account:update', 'masterdata', 'supplier-bank-account', 'update', true, 'Sửa tài khoản ngân hàng của nhà cung cấp');
