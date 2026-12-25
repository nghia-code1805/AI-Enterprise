-- Chi phí của bảng lương để hạch toán (GĐ 4 lát 4, thiết kế GĐ 4 mục 7.3, ADR 0058).

alter table hr.payroll
    add column expected_entries integer not null default 0 check (expected_entries >= 0), -- số bút toán phải chờ, đặt lúc duyệt đủ cấp
    add column posted_entries   integer not null default 0,                               -- số bút toán bộ hạch toán đã ghi
    add constraint payroll_posted_entries_ck check (posted_entries between 0 and expected_entries);

create table hr.payroll_cost_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    payroll_id           uuid          not null,
    line_no              integer       not null check (line_no > 0),
    kind                 text          not null
                         check (kind in ('WAGE', 'EMPLOYER_COST', 'SOCIAL_INSURANCE', 'HEALTH_INSURANCE',
                                         'UNEMPLOYMENT_INSURANCE', 'UNION_FEE', 'INCOME_TAX', 'OTHER_PAYABLE')),
    account_code         varchar(20),                     -- tài khoản chi phí, hoặc tài khoản Có của khoản khác
    org_unit_id          uuid,                            -- đơn vị chịu chi phí
    production_order_id  uuid,                            -- lệnh của tiền khoán (mfg, không khóa ngoại)
    amount               numeric(19,0) not null check (amount <> 0), -- âm khi phiếu báo công đoạn hoặc lương bị trừ ngược
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint payroll_cost_line_uq unique (tenant_id, payroll_id, line_no),
    constraint payroll_cost_line_account_ck
        check ((account_code is not null) = (kind in ('WAGE', 'EMPLOYER_COST', 'OTHER_PAYABLE'))),
    constraint payroll_cost_line_unit_ck
        check ((org_unit_id is not null) = (kind in ('WAGE', 'EMPLOYER_COST'))),
    constraint payroll_cost_line_order_ck check (production_order_id is null or kind = 'WAGE'),
    constraint payroll_cost_line_payroll_fk foreign key (tenant_id, payroll_id) references hr.payroll (tenant_id, id)
);
alter table hr.payroll_cost_line enable row level security;
alter table hr.payroll_cost_line force row level security;
create policy payroll_cost_line_tenant_isolation on hr.payroll_cost_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.payroll_cost_line from mep_readonly;
create trigger payroll_cost_line_forbid_change_when_posted
    before insert or update or delete on hr.payroll_cost_line
    for each row execute function plt.forbid_line_change_when_header_posted('hr.payroll', 'payroll_id');
comment on table hr.payroll_cost_line is 'Số tổng của bảng lương theo loại, tài khoản, đơn vị, lệnh: nguồn của sự kiện hạch toán và của phiếu đảo';
