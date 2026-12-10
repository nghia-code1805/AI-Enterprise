-- Hệ thống tài khoản kế toán TT99 (ADR 0029) — module accounting, schema acc.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema.
--
-- Hai tầng: acc.system_account là danh mục của nhà nước (Phụ lục II Thông tư 99), dùng chung mọi tenant nên không có tenant_id
-- và không có RLS; ứng dụng chỉ đọc, đổi danh mục là một migration mới (luật đổi thì có phiên bản mới của danh mục, không do
-- tenant hay request sửa). acc.account là tài khoản chi tiết do từng tenant mở dưới một tài khoản của danh mục; có RLS, không
-- xóa cứng (mục 12), ngừng dùng là status = INACTIVE.
-- Quyền accounting.account:* thêm ở migration schema plt cùng đợt, vì plt.permission thuộc plt.

-- global: danh mục tài khoản kế toán theo Thông tư 99/2025/TT-BTC, dùng chung mọi tenant; ứng dụng chỉ đọc, đổi bằng migration
create table acc.system_account (
    id             uuid         primary key,       -- nạp bằng migration nên dùng gen_random_uuid()
    code           varchar(10)  not null,          -- số hiệu tài khoản (111, 1121…), chỉ chữ số
    name           varchar(300) not null,
    account_level  smallint     not null,          -- 1: cấp 1; 2, 3, 4: cấp con theo Phụ lục II
    parent_code    varchar(10),                    -- tài khoản cha trong danh mục; null với cấp 1
    source_doc     text         not null,          -- căn cứ (Thông tư 99/2025/TT-BTC, Phụ lục II) để đối chiếu văn bản gốc
    effective_from date         not null,
    effective_to   date,                           -- luật bỏ tài khoản thì đặt ngày cuối còn hiệu lực, không xóa dòng (tenant có thể đã mở tài khoản dưới nó); null: còn hiệu lực
    created_at     timestamptz  not null,
    created_by     uuid         not null,
    constraint system_account_code_uq unique (code),
    constraint system_account_code_ck check (code ~ '^[0-9]{3,10}$'),
    constraint system_account_period_ck check (effective_to is null or effective_to >= effective_from),
    constraint system_account_level_ck check (account_level between 1 and 4),
    constraint system_account_root_ck check ((account_level = 1) = (parent_code is null)),
    constraint system_account_parent_ck check (parent_code is null or (code <> parent_code and starts_with(code, parent_code))),
    constraint system_account_parent_fk foreign key (parent_code) references acc.system_account (code)
);

create index system_account_parent_idx on acc.system_account (parent_code);

comment on table acc.system_account is 'global: danh mục tài khoản kế toán theo Thông tư 99/2025/TT-BTC (Phụ lục II), dùng chung mọi tenant; ứng dụng chỉ đọc, đổi danh mục bằng migration (ADR 0029)';
comment on column acc.system_account.code is 'Số hiệu tài khoản, duy nhất toàn hệ thống; tài khoản chi tiết của tenant bắt đầu bằng số hiệu cấp 1 và dài hơn';
comment on column acc.system_account.account_level is '1 là tài khoản cấp 1 (71 tài khoản theo TT99); 2 đến 4 là cấp con của Phụ lục II';
comment on column acc.system_account.effective_to is 'Ngày cuối còn hiệu lực khi luật bỏ tài khoản; không mở được tài khoản chi tiết mới dưới tài khoản đã hết hiệu lực; dòng không bao giờ bị xóa';
comment on column acc.system_account.source_doc is 'Văn bản căn cứ; đối chiếu văn bản gốc trước khi dùng thật (mục 14)';

revoke insert, update, delete, truncate on acc.system_account from mep_app;
grant select on acc.system_account to mep_app, mep_readonly;

-- ---------------------------------------------------------------- acc.account

create table acc.account (
    id          uuid         primary key,       -- UUID v7 do ứng dụng sinh (ADR 0010)
    tenant_id   uuid         not null,
    code        varchar(20)  not null,          -- số hiệu tài khoản chi tiết, bắt đầu bằng system_code và dài hơn
    name        varchar(200) not null,
    system_code varchar(10)  not null,          -- tài khoản cấp 1 của danh mục mà tài khoản này thuộc về
    parent_id   uuid,                           -- tài khoản chi tiết cha cùng tenant; null: nằm ngay dưới tài khoản của danh mục
    status      text         not null,          -- ACTIVE | INACTIVE
    version     bigint       not null,
    created_at  timestamptz  not null,
    created_by  uuid         not null,
    updated_at  timestamptz  not null,
    updated_by  uuid         not null,
    constraint account_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint account_code_ck check (code ~ '^[0-9][0-9A-Za-z._-]*$'),
    constraint account_under_system_ck check (code <> system_code and starts_with(code, system_code)),
    constraint account_not_own_parent_ck check (parent_id is null or parent_id <> id),
    constraint account_tenant_id_uq unique (tenant_id, id),
    constraint account_parent_fk foreign key (tenant_id, parent_id) references acc.account (tenant_id, id),
    constraint account_system_fk foreign key (system_code) references acc.system_account (code)
);

create unique index account_code_uq on acc.account (tenant_id, lower(code));
create index account_parent_idx on acc.account (tenant_id, parent_id);
create index account_system_idx on acc.account (system_code, tenant_id);

comment on table acc.account is 'Tài khoản kế toán chi tiết của tenant, mở dưới một tài khoản cấp 1 của acc.system_account; không xóa, ngừng dùng là INACTIVE (ADR 0029)';
comment on column acc.account.code is 'Số hiệu duy nhất trong tenant không phân biệt hoa thường, không trùng số hiệu nào của danh mục (service kiểm), không đổi sau khi tạo';
comment on column acc.account.system_code is 'Tài khoản cấp 1 của danh mục TT99 mà tài khoản này thuộc về; số hiệu của tài khoản bắt đầu bằng mã này';
comment on column acc.account.parent_id is 'Tài khoản chi tiết cha (khóa ngoại ghép); số hiệu cha là tiền tố của số hiệu con nên không có chu trình';
comment on column acc.account.status is 'ACTIVE: dùng được; INACTIVE: ngừng dùng, vẫn đọc được';

alter table acc.account enable row level security;
alter table acc.account force row level security;
create policy account_tenant_isolation on acc.account
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on acc.account from mep_app;
