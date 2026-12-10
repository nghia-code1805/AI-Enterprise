-- Dữ liệu chủ lát 1 (ADR 0028): cây tổ chức, đơn vị tính, kho, vị trí — module masterdata, schema md.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Dữ liệu chủ không xóa cứng (mục 12): ngừng dùng là status = INACTIVE, nên mep_app bị thu quyền delete. Mã (code) không đổi
-- sau khi tạo: chứng từ và nhập danh mục tham chiếu theo mã. Cây tổ chức và quy tắc loại cha–con kiểm ở service; ở đây chỉ
-- giữ những gì database tự bảo đảm được (mã duy nhất không phân biệt hoa thường, khóa ngoại ghép, vị trí cha cùng kho, không tự làm cha của chính mình).
-- Quyền masterdata.* của các bảng này thêm ở migration schema plt cùng đợt (V202612101410), vì plt.permission thuộc plt.

-- ---------------------------------------------------------------- md.org_unit

create table md.org_unit (
    id          uuid         primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id   uuid         not null,
    code        varchar(50)  not null,
    name        varchar(200) not null,
    unit_type   text         not null,          -- LEGAL_ENTITY | BRANCH | FACTORY | WORKSHOP | DEPARTMENT | COST_CENTER
    parent_id   uuid,                           -- null chỉ với LEGAL_ENTITY (service kiểm loại cha–con)
    tax_code    varchar(20),                    -- mã số thuế, chỉ dùng cho pháp nhân
    status      text         not null,          -- ACTIVE | INACTIVE
    version     bigint       not null,
    created_at  timestamptz  not null,
    created_by  uuid         not null,
    updated_at  timestamptz  not null,
    updated_by  uuid         not null,
    constraint org_unit_type_ck check (unit_type in ('LEGAL_ENTITY', 'BRANCH', 'FACTORY', 'WORKSHOP', 'DEPARTMENT', 'COST_CENTER')),
    constraint org_unit_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint org_unit_code_ck check (code ~ '^[A-Za-z0-9][A-Za-z0-9._-]*$'),
    constraint org_unit_root_ck check ((unit_type = 'LEGAL_ENTITY') = (parent_id is null)),
    constraint org_unit_not_own_parent_ck check (parent_id is null or parent_id <> id),
    constraint org_unit_tax_code_ck check (tax_code is null or unit_type = 'LEGAL_ENTITY'),
    constraint org_unit_tenant_id_uq unique (tenant_id, id),
    constraint org_unit_parent_fk foreign key (tenant_id, parent_id) references md.org_unit (tenant_id, id)
);

create unique index org_unit_code_uq on md.org_unit (tenant_id, lower(code));
create index org_unit_parent_idx on md.org_unit (tenant_id, parent_id);

comment on table md.org_unit is 'Cơ cấu tổ chức của tenant: pháp nhân, chi nhánh, nhà máy, phân xưởng, phòng ban, trung tâm chi phí, thành cây qua parent_id; id là phạm vi dữ liệu của plt.user_role.org_unit_id (ADR 0028)';
comment on column md.org_unit.code is 'Mã đơn vị, duy nhất trong tenant không phân biệt hoa thường, không đổi sau khi tạo';
comment on column md.org_unit.unit_type is 'LEGAL_ENTITY (gốc), BRANCH, FACTORY, WORKSHOP, DEPARTMENT, COST_CENTER; loại cha–con kiểm ở service';
comment on column md.org_unit.parent_id is 'Đơn vị cha cùng tenant (khóa ngoại ghép); null khi là pháp nhân';
comment on column md.org_unit.status is 'ACTIVE: dùng được; INACTIVE: ngừng dùng, vẫn đọc được';

alter table md.org_unit enable row level security;
alter table md.org_unit force row level security;
create policy org_unit_tenant_isolation on md.org_unit
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.org_unit from mep_app;

-- ---------------------------------------------------------------- md.uom

create table md.uom (
    id          uuid         primary key,
    tenant_id   uuid         not null,
    code        varchar(20)  not null,
    name        varchar(100) not null,
    decimals    smallint     not null,          -- số chữ số lẻ tối đa của số lượng tính theo đơn vị này (0 = chỉ số nguyên)
    status      text         not null,          -- ACTIVE | INACTIVE
    version     bigint       not null,
    created_at  timestamptz  not null,
    created_by  uuid         not null,
    updated_at  timestamptz  not null,
    updated_by  uuid         not null,
    constraint uom_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint uom_decimals_ck check (decimals between 0 and 4),
    constraint uom_code_ck check (code ~ '^[A-Za-z0-9][A-Za-z0-9._/-]*$'),
    constraint uom_tenant_id_uq unique (tenant_id, id)
);

create unique index uom_code_uq on md.uom (tenant_id, lower(code));

comment on table md.uom is 'Đơn vị tính của tenant (kg, cái, hộp…); mặt hàng và quy đổi trỏ tới đây, nên "kg" và "KG" không thành hai đơn vị (ADR 0028)';
comment on column md.uom.decimals is 'Số chữ số lẻ tối đa của số lượng (0 đến 4, khớp scale 4 của số lượng)';

alter table md.uom enable row level security;
alter table md.uom force row level security;
create policy uom_tenant_isolation on md.uom
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.uom from mep_app;

-- ---------------------------------------------------------------- md.warehouse

create table md.warehouse (
    id             uuid         primary key,
    tenant_id      uuid         not null,
    code           varchar(50)  not null,
    name           varchar(200) not null,
    warehouse_type text         not null,       -- STANDARD | CONSIGNMENT | WORK_IN_PROGRESS | DEFECTIVE
    org_unit_id    uuid         not null,       -- đơn vị sở hữu kho (nhà máy, chi nhánh…): phạm vi dữ liệu của chứng từ kho
    address        varchar(500),
    status         text         not null,       -- ACTIVE | INACTIVE
    version        bigint       not null,
    created_at     timestamptz  not null,
    created_by     uuid         not null,
    updated_at     timestamptz  not null,
    updated_by     uuid         not null,
    constraint warehouse_type_ck check (warehouse_type in ('STANDARD', 'CONSIGNMENT', 'WORK_IN_PROGRESS', 'DEFECTIVE')),
    constraint warehouse_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint warehouse_code_ck check (code ~ '^[A-Za-z0-9][A-Za-z0-9._-]*$'),
    constraint warehouse_tenant_id_uq unique (tenant_id, id),
    constraint warehouse_org_unit_fk foreign key (tenant_id, org_unit_id) references md.org_unit (tenant_id, id)
);

create unique index warehouse_code_uq on md.warehouse (tenant_id, lower(code));
create index warehouse_org_unit_idx on md.warehouse (tenant_id, org_unit_id);

comment on table md.warehouse is 'Kho của tenant: kho thường, kho hàng gửi bán, kho dở dang tại xưởng, kho hàng lỗi; thuộc một đơn vị tổ chức';
comment on column md.warehouse.warehouse_type is 'STANDARD: kho thường; CONSIGNMENT: hàng gửi bán; WORK_IN_PROGRESS: dở dang tại xưởng; DEFECTIVE: hàng lỗi';
comment on column md.warehouse.org_unit_id is 'Đơn vị tổ chức sở hữu kho (khóa ngoại ghép tới md.org_unit); người giữ vai trò ở đơn vị này hoặc đơn vị cha thấy chứng từ của kho (ADR 0028)';

alter table md.warehouse enable row level security;
alter table md.warehouse force row level security;
create policy warehouse_tenant_isolation on md.warehouse
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.warehouse from mep_app;

-- ---------------------------------------------------------------- md.location

create table md.location (
    id             uuid         primary key,
    tenant_id      uuid         not null,
    warehouse_id   uuid         not null,
    code           varchar(50)  not null,
    name           varchar(200) not null,
    location_type  text         not null,       -- ZONE | RACK | BIN
    parent_id      uuid,                        -- ZONE không có cha; RACK dưới ZONE; BIN dưới RACK hoặc ZONE (service kiểm)
    status         text         not null,       -- ACTIVE | INACTIVE
    version        bigint       not null,
    created_at     timestamptz  not null,
    created_by     uuid         not null,
    updated_at     timestamptz  not null,
    updated_by     uuid         not null,
    constraint location_type_ck check (location_type in ('ZONE', 'RACK', 'BIN')),
    constraint location_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint location_code_ck check (code ~ '^[A-Za-z0-9][A-Za-z0-9._-]*$'),
    constraint location_zone_root_ck check ((location_type = 'ZONE') = (parent_id is null)),
    constraint location_not_own_parent_ck check (parent_id is null or parent_id <> id),
    constraint location_tenant_id_uq unique (tenant_id, id),
    constraint location_warehouse_id_uq unique (tenant_id, warehouse_id, id),
    constraint location_warehouse_fk foreign key (tenant_id, warehouse_id) references md.warehouse (tenant_id, id),
    constraint location_parent_fk foreign key (tenant_id, warehouse_id, parent_id) references md.location (tenant_id, warehouse_id, id)
);

create unique index location_code_uq on md.location (tenant_id, warehouse_id, lower(code));
create index location_parent_idx on md.location (tenant_id, warehouse_id, parent_id);

comment on table md.location is 'Vị trí trong kho (khu, kệ, ô), thành cây qua parent_id; mã duy nhất trong từng kho';
comment on column md.location.location_type is 'ZONE: khu (gốc); RACK: kệ; BIN: ô';
comment on column md.location.parent_id is 'Vị trí cha cùng kho (khóa ngoại ghép (tenant_id, warehouse_id, parent_id)); null khi là khu';

alter table md.location enable row level security;
alter table md.location force row level security;
create policy location_tenant_isolation on md.location
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.location from mep_app;
