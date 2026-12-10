-- Dữ liệu chủ lát 3 (ADR 0028): mặt hàng và quy đổi đơn vị tính.
-- Khóa ngoại chỉ trong schema md (cùng module): mặt hàng trỏ đơn vị tính cơ sở, quy đổi trỏ mặt hàng và đơn vị tính.

-- ---------------------------------------------------------------- md.item

create table md.item (
    id                uuid         primary key,
    tenant_id         uuid         not null,
    code              varchar(50)  not null,
    name              varchar(200) not null,
    item_type         text         not null,        -- RAW_MATERIAL | SEMI_FINISHED | FINISHED_GOOD | MERCHANDISE | TOOL | SERVICE
    accounting_group  text         not null,        -- RAW_MATERIAL | SEMI_FINISHED | FINISHED_GOODS | MERCHANDISE | TOOLS | SERVICE
    base_uom_id       uuid         not null,        -- đơn vị tính cơ sở: tồn kho và giá tính theo đơn vị này
    tracking          text         not null,        -- NONE | LOT | SERIAL
    has_expiry        boolean      not null,        -- có hạn dùng (chỉ khi theo dõi theo lô)
    shelf_life_days   integer,                      -- hạn dùng mặc định tính từ ngày sản xuất, ngày; trống nếu không có hạn dùng
    status            text         not null,        -- ACTIVE | INACTIVE
    version           bigint       not null,
    created_at        timestamptz  not null,
    created_by        uuid         not null,
    updated_at        timestamptz  not null,
    updated_by        uuid         not null,
    constraint item_type_ck check (item_type in
        ('RAW_MATERIAL', 'SEMI_FINISHED', 'FINISHED_GOOD', 'MERCHANDISE', 'TOOL', 'SERVICE')),
    constraint item_accounting_group_ck check (accounting_group in
        ('RAW_MATERIAL', 'SEMI_FINISHED', 'FINISHED_GOODS', 'MERCHANDISE', 'TOOLS', 'SERVICE')),
    constraint item_tracking_ck check (tracking in ('NONE', 'LOT', 'SERIAL')),
    constraint item_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint item_code_ck check (code ~ '^[A-Za-z0-9][A-Za-z0-9._/-]*$'),
    -- dịch vụ không có tồn kho: không theo dõi lô/serial, không hạn dùng
    constraint item_service_untracked_ck check (item_type <> 'SERVICE' or (tracking = 'NONE' and not has_expiry)),
    -- nhóm hạch toán SERVICE dành riêng cho dịch vụ: hàng tồn kho không ghi nhầm vào tài khoản dịch vụ và ngược lại
    constraint item_service_group_ck check ((item_type = 'SERVICE') = (accounting_group = 'SERVICE')),
    -- hạn dùng cần theo dõi theo lô (mỗi lô một hạn); số ngày hạn dùng chỉ có khi có hạn dùng
    constraint item_expiry_ck check (
        (not has_expiry or tracking = 'LOT')
        and (shelf_life_days is null or (has_expiry and shelf_life_days between 1 and 36500))),
    constraint item_tenant_id_uq unique (tenant_id, id),
    constraint item_uom_fk foreign key (tenant_id, base_uom_id) references md.uom (tenant_id, id)
);

create unique index item_code_uq on md.item (tenant_id, lower(code));
create index item_uom_ix on md.item (tenant_id, base_uom_id);

comment on table md.item is 'Mặt hàng (NVL, bán thành phẩm, sản phẩm, hàng hóa, CCDC, dịch vụ) của tenant; nhóm hạch toán chỉ là nhãn, tài khoản do acc.posting_rule quyết định (ADR 0028)';
comment on column md.item.accounting_group is 'Nhóm hạch toán (mục 3): mặc định suy từ loại mặt hàng, sửa được; md không biết số tài khoản';
comment on column md.item.base_uom_id is 'Đơn vị tính cơ sở (id của md.uom); không đổi sau khi tạo';
comment on column md.item.tracking is 'Theo dõi tồn kho: NONE, LOT (theo lô), SERIAL (theo số seri); không đổi sau khi tạo';
comment on column md.item.has_expiry is 'Có hạn dùng; không đổi sau khi tạo';

alter table md.item enable row level security;
alter table md.item force row level security;
create policy item_tenant_isolation on md.item
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.item from mep_app;

-- ---------------------------------------------------------------- md.uom_conversion

create table md.uom_conversion (
    id          uuid          primary key,
    tenant_id   uuid          not null,
    item_id     uuid          not null,             -- id của md.item
    uom_id      uuid          not null,             -- đơn vị tính quy đổi (id của md.uom), khác đơn vị cơ sở của mặt hàng
    factor      numeric(19,6) not null,             -- 1 đơn vị quy đổi = factor đơn vị cơ sở (1 thùng = 24 cái: 24; 1 g = 0,001 kg)
    status      text          not null,             -- ACTIVE | INACTIVE
    version     bigint        not null,
    created_at  timestamptz   not null,
    created_by  uuid          not null,
    updated_at  timestamptz   not null,
    updated_by  uuid          not null,
    constraint uom_conversion_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint uom_conversion_factor_ck check (factor > 0),
    constraint uom_conversion_tenant_id_uq unique (tenant_id, id),
    constraint uom_conversion_item_fk foreign key (tenant_id, item_id) references md.item (tenant_id, id),
    constraint uom_conversion_uom_fk foreign key (tenant_id, uom_id) references md.uom (tenant_id, id)
);

-- Hệ số không sửa được: đổi hệ số là ngừng dùng dòng cũ và thêm dòng mới, nên chỉ ràng buộc duy nhất trong các dòng đang dùng.
create unique index uom_conversion_active_uq on md.uom_conversion (tenant_id, item_id, uom_id) where status = 'ACTIVE';
create index uom_conversion_item_ix on md.uom_conversion (tenant_id, item_id);
create index uom_conversion_uom_ix on md.uom_conversion (tenant_id, uom_id);

comment on table md.uom_conversion is 'Quy đổi từ một đơn vị tính sang đơn vị cơ sở của mặt hàng (ADR 0028); hệ số không đổi, đổi hệ số là thêm dòng mới';
comment on column md.uom_conversion.factor is '1 đơn vị quy đổi = factor đơn vị cơ sở của mặt hàng (scale 6, không phải số lượng nên không theo scale 4)';

alter table md.uom_conversion enable row level security;
alter table md.uom_conversion force row level security;
create policy uom_conversion_tenant_isolation on md.uom_conversion
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.uom_conversion from mep_app;
