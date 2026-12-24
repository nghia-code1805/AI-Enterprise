-- Giá thành theo lệnh sản xuất (GĐ 3 lát 3, mục 7, ADR 0052, thiết kế GĐ 3 mục 9) — module accounting, schema acc.
-- acc.cost_allocation_basis: tiêu thức chia 622, 627 của từng đơn vị.
-- acc.costing_run: chứng từ giá thành của một tháng; các bảng còn lại là dòng của nó. Kế toán nhập costing_exclusion và
-- costing_wip_override; hệ thống tính cost_sheet, costing_run_allocation, costing_run_variance.

create table acc.cost_allocation_basis (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- đơn vị ghi chi phí; id của md.org_unit, không khóa ngoại
    element              text          not null check (element in ('LABOR', 'OVERHEAD')),
    basis                text          not null
                         check (basis in ('LABOR_HOURS', 'MACHINE_HOURS', 'PIECEWORK', 'MATERIAL_COST')),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null
);

create unique index cost_allocation_basis_unit_uq on acc.cost_allocation_basis (tenant_id, org_unit_id, element);

alter table acc.cost_allocation_basis enable row level security;
alter table acc.cost_allocation_basis force row level security;
create policy cost_allocation_basis_tenant_isolation on acc.cost_allocation_basis
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table acc.cost_allocation_basis is 'Tiêu thức chia chi phí nhân công (LABOR, 622) và chi phí chung (OVERHEAD, 627) của một đơn vị cho các lệnh; đơn vị không có dòng thì chia theo giờ công (ADR 0052)';

-- ---------------------------------------------------------------- acc.costing_run

create table acc.costing_run (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date             date          not null,          -- ngày cuối tháng tính giá (phiếu đảo: cùng ngày chứng từ gốc)
    doc_no               varchar(30),                     -- GT-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status               text          not null default 'DRAFT'
                         check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id       uuid,                            -- chứng từ giá thành bị đảo, nếu đây là phiếu đảo
    retention_class      varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until      date,
    content_hash         char(64),
    period_year          integer       not null,
    period_month         integer       not null,
    wip_method           text          not null check (wip_method in ('MATERIAL', 'EQUIVALENT_UNITS')),
    total_cost           numeric(19,0) not null,          -- tổng giá thành hàng nhập kho trong tháng
    total_excluded       numeric(19,0) not null check (total_excluded >= 0), -- tổng chi phí vượt mức vào 632
    total_variance       numeric(19,0) not null,          -- tổng chênh lệch so với giá tạm
    description          text          not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint costing_run_month_ck check (period_month between 1 and 12 and period_year between 2000 and 2999),
    constraint costing_run_date_ck check (
        doc_date = ((make_date(period_year, period_month, 1) + interval '1 month')::date - 1)),
    constraint costing_run_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint costing_run_tenant_id_uq unique (tenant_id, id),
    constraint costing_run_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.costing_run (tenant_id, id)
);

create unique index costing_run_doc_no_uq on acc.costing_run (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index costing_run_reversal_uq on acc.costing_run (tenant_id, reversal_of_id);
create index costing_run_period_idx on acc.costing_run (tenant_id, period_year, period_month);
create index costing_run_date_idx on acc.costing_run (tenant_id, doc_date);

alter table acc.costing_run enable row level security;
alter table acc.costing_run force row level security;
create policy costing_run_tenant_isolation on acc.costing_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger costing_run_forbid_delete before delete on acc.costing_run
    for each row execute function plt.forbid_delete_unless_draft();
create trigger costing_run_forbid_change_when_posted before update on acc.costing_run
    for each row execute function plt.forbid_change_when_posted();
create trigger costing_run_forbid_status_regression before update on acc.costing_run
    for each row execute function plt.forbid_status_regression();

comment on table acc.costing_run is 'Chứng từ giá thành COSTING_RUN (GT) của một tháng: hệ thống tính từ sổ cái, phiếu báo công đoạn và dòng chảy hàng; mỗi tháng một chứng từ còn hiệu lực (ADR 0052)';

-- ---------------------------------------------------------------- acc.costing_exclusion

create table acc.costing_exclusion (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    costing_run_id       uuid          not null,
    line_no              integer       not null check (line_no > 0),
    production_order_id  uuid,                            -- lệnh; trống khi loại khỏi chi phí chung của đơn vị
    org_unit_id          uuid,                            -- đơn vị ghi chi phí chung; trống khi loại khỏi một lệnh
    account_code         varchar(20)   not null,          -- tài khoản đang giữ chi phí (621…, 622…, 627…, 154… của lệnh)
    amount               numeric(19,0) not null check (amount > 0),
    reason               varchar(500)  not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint costing_exclusion_owner_ck check ((production_order_id is null) <> (org_unit_id is null)),
    constraint costing_exclusion_run_fk foreign key (tenant_id, costing_run_id) references acc.costing_run (tenant_id, id)
);

create unique index costing_exclusion_run_no_uq on acc.costing_exclusion (tenant_id, costing_run_id, line_no);

alter table acc.costing_exclusion enable row level security;
alter table acc.costing_exclusion force row level security;
create policy costing_exclusion_tenant_isolation on acc.costing_exclusion
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger costing_exclusion_forbid_change_when_header_posted
    before insert or update or delete on acc.costing_exclusion
    for each row execute function plt.forbid_line_change_when_header_posted('acc.costing_run', 'costing_run_id');

comment on table acc.costing_exclusion is 'Chi phí vượt mức bình thường kế toán nhập kèm lý do: không tính vào giá thành, ghi thẳng 632 (Q-13, ADR 0052)';

-- ---------------------------------------------------------------- acc.costing_wip_override

create table acc.costing_wip_override (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    costing_run_id       uuid          not null,
    line_no              integer       not null check (line_no > 0),
    production_order_id  uuid          not null,          -- id của mfg.production_order
    wip_quantity         numeric(19,4) check (wip_quantity >= 0),    -- số sản phẩm dở dang theo kiểm kê
    material_amount      numeric(19,0) check (material_amount >= 0), -- hoặc tiền nguyên vật liệu nằm trong dở dang
    reason               varchar(500)  not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint costing_wip_override_value_ck check ((wip_quantity is null) <> (material_amount is null)),
    constraint costing_wip_override_run_fk foreign key (tenant_id, costing_run_id) references acc.costing_run (tenant_id, id)
);

create unique index costing_wip_override_run_no_uq on acc.costing_wip_override (tenant_id, costing_run_id, line_no);

alter table acc.costing_wip_override enable row level security;
alter table acc.costing_wip_override force row level security;
create policy costing_wip_override_tenant_isolation on acc.costing_wip_override
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger costing_wip_override_forbid_change_when_header_posted
    before insert or update or delete on acc.costing_wip_override
    for each row execute function plt.forbid_line_change_when_header_posted('acc.costing_run', 'costing_run_id');

comment on table acc.costing_wip_override is 'Dở dang cuối tháng kế toán nhập theo kiểm kê, thay cho số hệ thống tính, kèm lý do (Q-12, ADR 0052)';

-- ---------------------------------------------------------------- acc.cost_sheet

create table acc.cost_sheet (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    costing_run_id       uuid          not null,
    line_no              integer       not null check (line_no > 0),
    production_order_id  uuid          not null,          -- id của mfg.production_order
    workshop_id          uuid          not null,          -- phân xưởng của lệnh; id của md.org_unit
    item_id              uuid          not null,          -- id của md.item
    cost_level           integer       not null check (cost_level >= 0), -- cấp tính: 0 không dùng bán thành phẩm làm trong tháng
    closed               boolean       not null,          -- lệnh đã đóng tới cuối tháng
    opening_material     numeric(19,0) not null,  -- dở dang đầu tháng
    opening_labor        numeric(19,0) not null,
    opening_overhead     numeric(19,0) not null,
    material_cost        numeric(19,0) not null,  -- 621 trên sổ cái
    variance_in          numeric(19,0) not null,  -- chênh lệch giá của bán thành phẩm đã dùng
    labor_cost           numeric(19,0) not null,
    overhead_cost        numeric(19,0) not null,
    excluded_amount      numeric(19,0) not null,  -- phần vượt mức đã loại
    scrap_amount         numeric(19,0) not null,  -- phế liệu thu hồi
    closing_material     numeric(19,0) not null,  -- dở dang cuối tháng
    closing_labor        numeric(19,0) not null,
    closing_overhead     numeric(19,0) not null,
    received_quantity    numeric(19,4) not null,          -- nhập kho trong tháng, đơn vị cơ sở
    wip_quantity         numeric(19,4) not null,
    equivalent_quantity  numeric(19,4) not null,          -- số dở dang quy ra sản phẩm hoàn thành
    total_cost           numeric(19,0) not null,
    unit_cost            numeric(19,4),                   -- trống khi tháng không nhập
    provisional_amount   numeric(19,0) not null,          -- giá tạm đã nhập kho
    variance_amount      numeric(19,0) not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint cost_sheet_variance_ck check (variance_amount = total_cost - provisional_amount),
    constraint cost_sheet_run_fk foreign key (tenant_id, costing_run_id) references acc.costing_run (tenant_id, id)
);

create unique index cost_sheet_run_no_uq on acc.cost_sheet (tenant_id, costing_run_id, line_no);

alter table acc.cost_sheet enable row level security;
alter table acc.cost_sheet force row level security;
create policy cost_sheet_tenant_isolation on acc.cost_sheet
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger cost_sheet_forbid_change_when_header_posted
    before insert or update or delete on acc.cost_sheet
    for each row execute function plt.forbid_line_change_when_header_posted('acc.costing_run', 'costing_run_id');

comment on table acc.cost_sheet is 'Bảng giá thành của một lệnh trong tháng: dở dang đầu, chi phí ba khoản mục, dở dang cuối, tổng và đơn giá thực tế, chênh lệch so với giá tạm (mục 7, ADR 0052)';

-- ---------------------------------------------------------------- acc.costing_run_allocation

create table acc.costing_run_allocation (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    costing_run_id       uuid          not null,
    line_no              integer       not null check (line_no > 0),
    account_code         varchar(20)   not null,          -- 622… hoặc 627…
    org_unit_id          uuid          not null,          -- đơn vị ghi chi phí chung
    production_order_id  uuid          not null,          -- lệnh nhận
    basis                text          not null
                         check (basis in ('LABOR_HOURS', 'MACHINE_HOURS', 'PIECEWORK', 'MATERIAL_COST')),
    weight               numeric(19,4) not null check (weight > 0),
    amount               numeric(19,0) not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint costing_run_allocation_run_fk foreign key (tenant_id, costing_run_id) references acc.costing_run (tenant_id, id)
);

create unique index costing_run_allocation_run_no_uq on acc.costing_run_allocation (tenant_id, costing_run_id, line_no);

alter table acc.costing_run_allocation enable row level security;
alter table acc.costing_run_allocation force row level security;
create policy costing_run_allocation_tenant_isolation on acc.costing_run_allocation
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger costing_run_allocation_forbid_change_when_header_posted
    before insert or update or delete on acc.costing_run_allocation
    for each row execute function plt.forbid_line_change_when_header_posted('acc.costing_run', 'costing_run_id');

comment on table acc.costing_run_allocation is 'Chi phí nhân công, chi phí chung của một đơn vị chia cho từng lệnh theo tiêu thức (ADR 0052)';

-- ---------------------------------------------------------------- acc.costing_run_variance

create table acc.costing_run_variance (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    costing_run_id       uuid          not null,
    line_no              integer       not null check (line_no > 0),
    item_id              uuid          not null,          -- id của md.item
    target               text          not null check (target in ('STOCK', 'ORDER', 'COGS')),
    warehouse_id         uuid,                            -- kho giữ hàng còn tồn (STOCK); id của md.warehouse
    consignment          boolean       not null,          -- kho hàng gửi bán: tài khoản 157
    production_order_id  uuid,                            -- lệnh đã dùng bán thành phẩm (ORDER)
    quantity             numeric(19,4) not null,          -- số lượng làm trọng số
    amount               numeric(19,0) not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint costing_run_variance_target_ck check ((target = 'STOCK') = (warehouse_id is not null) and (target = 'ORDER') = (production_order_id is not null)),
    constraint costing_run_variance_run_fk foreign key (tenant_id, costing_run_id) references acc.costing_run (tenant_id, id)
);

create unique index costing_run_variance_run_no_uq on acc.costing_run_variance (tenant_id, costing_run_id, line_no);

alter table acc.costing_run_variance enable row level security;
alter table acc.costing_run_variance force row level security;
create policy costing_run_variance_tenant_isolation on acc.costing_run_variance
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger costing_run_variance_forbid_change_when_header_posted
    before insert or update or delete on acc.costing_run_variance
    for each row execute function plt.forbid_line_change_when_header_posted('acc.costing_run', 'costing_run_id');

comment on table acc.costing_run_variance is 'Chênh lệch giá thực tế so với giá tạm của một mặt hàng chia theo nơi hàng đang ở hoặc đã đi: tồn cuối tháng, lệnh khác, giá vốn (ADR 0052)';
