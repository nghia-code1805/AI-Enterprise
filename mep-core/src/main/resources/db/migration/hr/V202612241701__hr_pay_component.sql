-- Khoản lương tự khai có công thức và phụ cấp cố định của hợp đồng (GĐ 4 lát 2, thiết kế GĐ 4 mục 5, ADR 0057).

create table hr.pay_component (
    id             uuid          primary key,
    tenant_id      uuid          not null,
    code           varchar(40)   not null check (code ~ '^[A-Z][A-Z0-9_]*$'), -- tên gọi trong công thức, không đổi
    name           varchar(200)  not null check (name <> ''),
    kind           text          not null check (kind in ('EARNING', 'DEDUCTION', 'EMPLOYER_COST')),
    applies_to     text          not null check (applies_to in ('ALL', 'CONTRACT', 'INPUT')),
    print_order    integer       not null check (print_order >= 0),
    version        bigint        not null,
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    updated_at     timestamptz   not null,
    updated_by     uuid          not null,
    constraint pay_component_tenant_id_uq unique (tenant_id, id),
    constraint pay_component_code_uq unique (tenant_id, code)
);
alter table hr.pay_component enable row level security;
alter table hr.pay_component force row level security;
create policy pay_component_tenant_isolation on hr.pay_component
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on hr.pay_component from mep_app;
comment on table hr.pay_component is 'Khoản lương doanh nghiệp tự khai; khoản hệ thống (lương thời gian, bảo hiểm, thuế…) nằm trong code, không có dòng ở đây';

create table hr.pay_component_version (
    id             uuid          primary key,
    tenant_id      uuid          not null,
    component_id   uuid          not null,
    version_no     integer       not null check (version_no > 0),
    effective_from date          not null,
    status         text          not null check (status in ('DRAFT', 'ACTIVE', 'INACTIVE')),
    formula        varchar(500)  not null check (formula <> ''),
    tax_treatment  text          check (tax_treatment in ('TAXABLE', 'EXEMPT', 'EXEMPT_UP_TO')), -- chỉ khoản thu nhập
    exempt_param   varchar(100),                          -- khóa plt.legal_param của mức miễn thuế
    exempt_amount  numeric(19,0) check (exempt_amount > 0), -- mức miễn thuế doanh nghiệp tự nhập
    insurable      boolean       not null,                -- số trên hợp đồng tính vào lương đóng bảo hiểm
    overtime_base  boolean       not null,                -- số trên hợp đồng tính vào đơn giá giờ làm thêm
    account_code   varchar(20),                           -- tài khoản Nợ riêng của khoản thu nhập, hoặc tài khoản Có của loại khác
    version        bigint        not null,
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    updated_at     timestamptz   not null,
    updated_by     uuid          not null,
    constraint pay_component_version_exempt_ck check (
        num_nonnulls(exempt_param, exempt_amount) = case when tax_treatment = 'EXEMPT_UP_TO' then 1 else 0 end),
    constraint pay_component_version_tenant_id_uq unique (tenant_id, id),
    constraint pay_component_version_no_uq unique (tenant_id, component_id, version_no),
    constraint pay_component_version_component_fk foreign key (tenant_id, component_id) references hr.pay_component (tenant_id, id)
);
create unique index pay_component_version_effective_uq on hr.pay_component_version (tenant_id, component_id, effective_from)
    where status = 'ACTIVE';
alter table hr.pay_component_version enable row level security;
alter table hr.pay_component_version force row level security;
create policy pay_component_version_tenant_isolation on hr.pay_component_version
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table hr.pay_component_version is 'Phiên bản công thức của khoản lương; bản hiệu lực ở một ngày là bản ACTIVE có effective_from lớn nhất không sau ngày đó';

create table hr.contract_component (
    id             uuid          primary key,
    tenant_id      uuid          not null,
    contract_id    uuid          not null,
    component_id   uuid          not null,
    amount         numeric(19,0) not null check (amount > 0),
    version        bigint        not null,
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    updated_at     timestamptz   not null,
    updated_by     uuid          not null,
    constraint contract_component_uq unique (tenant_id, contract_id, component_id),
    constraint contract_component_contract_fk foreign key (tenant_id, contract_id) references hr.contract (tenant_id, id),
    constraint contract_component_component_fk foreign key (tenant_id, component_id) references hr.pay_component (tenant_id, id)
);
create index contract_component_component_idx on hr.contract_component (tenant_id, component_id);
alter table hr.contract_component enable row level security;
alter table hr.contract_component force row level security;
create policy contract_component_tenant_isolation on hr.contract_component
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger contract_component_forbid_change_when_posted
    before insert or update or delete on hr.contract_component
    for each row execute function plt.forbid_line_change_when_header_posted('hr.contract', 'contract_id');
revoke select on hr.contract_component from mep_readonly;
comment on table hr.contract_component is 'Phụ cấp cố định ghi trên hợp đồng hoặc phụ lục';
