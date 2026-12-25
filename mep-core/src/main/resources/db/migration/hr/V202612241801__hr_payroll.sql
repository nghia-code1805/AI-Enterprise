-- Bảng lương tháng (GĐ 4 lát 3, thiết kế GĐ 4 mục 7, ADR 0058). Kết quả tính do core-worker ghi.

create table hr.payroll (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- pháp nhân
    doc_date             date          not null,          -- ngày cuối tháng lương
    doc_no               varchar(30),                     -- BL-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status               text          not null default 'DRAFT'
                         check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id       uuid,
    retention_class      varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until      date,
    content_hash         char(64),
    pay_month            date          not null check (extract(day from pay_month) = 1),
    pay_date             date          not null check (pay_date >= pay_month), -- ngày trả dự kiến: tháng tính thuế
    note                 text,
    calc_request_no      integer       not null check (calc_request_no >= 0), -- lần yêu cầu tính gần nhất, 0 là chưa
    calc_requested_at    timestamptz,
    calculated_no        integer       not null default 0,   -- lần yêu cầu mà kết quả đang có trả lời
    calculated_at        timestamptz,
    source_hash          char(64),                        -- SHA-256 của mọi đầu vào của lần tính
    setup_snapshot       jsonb,                           -- tham số, lịch và công thức dùng chung của lần tính
    headcount            integer       not null default 0,
    error_count          integer       not null default 0,
    gross                numeric(19,0) not null default 0,
    employee_insurance   numeric(19,0) not null default 0,
    income_tax           numeric(19,0) not null default 0,
    other_deductions     numeric(19,0) not null default 0,
    net                  numeric(19,0) not null default 0,
    employer_cost        numeric(19,0) not null default 0,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint payroll_calculated_ck check (calculated_no <= calc_request_no),
    constraint payroll_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint payroll_tenant_id_uq unique (tenant_id, id),
    constraint payroll_reversal_fk foreign key (tenant_id, reversal_of_id) references hr.payroll (tenant_id, id)
);
create unique index payroll_doc_no_uq on hr.payroll (tenant_id, doc_no) where doc_no is not null;
create unique index payroll_reversal_uq on hr.payroll (tenant_id, reversal_of_id);
create index payroll_month_idx on hr.payroll (tenant_id, pay_month, org_unit_id);
alter table hr.payroll enable row level security;
alter table hr.payroll force row level security;
create policy payroll_tenant_isolation on hr.payroll
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.payroll from mep_readonly;
create trigger payroll_forbid_delete before delete on hr.payroll
    for each row execute function plt.forbid_delete_unless_draft();
create trigger payroll_forbid_change_when_posted before update on hr.payroll
    for each row execute function plt.forbid_change_when_posted();
create trigger payroll_forbid_status_regression before update on hr.payroll
    for each row execute function plt.forbid_status_regression();
comment on table hr.payroll is 'Bảng lương PAYROLL (BL) của một pháp nhân trong một tháng';

create table hr.payroll_input (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    payroll_id           uuid          not null,
    employee_id          uuid          not null,
    component_code       varchar(40)   not null,          -- mã khoản lương loại INPUT, hoặc ADJUSTMENT
    amount               numeric(19,0) not null check (amount <> 0), -- âm chỉ với ADJUSTMENT (truy thu)
    note                 varchar(500),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint payroll_input_uq unique (tenant_id, payroll_id, employee_id, component_code),
    constraint payroll_input_sign_ck check (amount > 0 or component_code = 'ADJUSTMENT'),
    constraint payroll_input_payroll_fk foreign key (tenant_id, payroll_id) references hr.payroll (tenant_id, id),
    constraint payroll_input_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create index payroll_input_employee_idx on hr.payroll_input (tenant_id, employee_id);
alter table hr.payroll_input enable row level security;
alter table hr.payroll_input force row level security;
create policy payroll_input_tenant_isolation on hr.payroll_input
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.payroll_input from mep_readonly;
create trigger payroll_input_forbid_change_when_posted
    before insert or update or delete on hr.payroll_input
    for each row execute function plt.forbid_line_change_when_header_posted('hr.payroll', 'payroll_id');
comment on table hr.payroll_input is 'Số nhập tay của tháng lương';

create table hr.payroll_override (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    payroll_id           uuid          not null,
    employee_id          uuid          not null,
    contribute           boolean       not null,          -- đóng bảo hiểm tháng này hay không, thay cho cách đếm ngày
    reason               varchar(500)  not null check (length(reason) >= 10),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint payroll_override_uq unique (tenant_id, payroll_id, employee_id),
    constraint payroll_override_payroll_fk foreign key (tenant_id, payroll_id) references hr.payroll (tenant_id, id),
    constraint payroll_override_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create index payroll_override_employee_idx on hr.payroll_override (tenant_id, employee_id);
alter table hr.payroll_override enable row level security;
alter table hr.payroll_override force row level security;
create policy payroll_override_tenant_isolation on hr.payroll_override
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.payroll_override from mep_readonly;
create trigger payroll_override_forbid_change_when_posted
    before insert or update or delete on hr.payroll_override
    for each row execute function plt.forbid_line_change_when_header_posted('hr.payroll', 'payroll_id');
comment on table hr.payroll_override is 'Nhân sự đổi việc đóng bảo hiểm của một người trong tháng, kèm lý do';

create table hr.payslip (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    payroll_id           uuid          not null,
    employee_id          uuid          not null,
    org_unit_id          uuid          not null,          -- đơn vị của nhân viên lúc tính
    cost_group           text          check (cost_group in ('DIRECT_LABOR', 'WORKSHOP', 'SALES', 'ADMIN')),
    worked_days          numeric(19,4) not null,
    paid_days            numeric(19,4) not null,
    unpaid_days          numeric(19,4) not null,
    overtime_hours       numeric(19,4) not null,
    night_hours          numeric(19,4) not null,
    dependents           integer       not null,
    gross                numeric(19,0) not null,
    exempt               numeric(19,0) not null,
    social_base          numeric(19,0) not null,
    unemployment_base    numeric(19,0) not null,
    employee_insurance   numeric(19,0) not null,
    taxable              numeric(19,0) not null,
    income_tax           numeric(19,0) not null,
    advance              numeric(19,0) not null,
    other_deductions     numeric(19,0) not null,
    net                  numeric(19,0) not null,
    employer_cost        numeric(19,0) not null,
    snapshot             jsonb         not null,          -- hợp đồng, công, tiền khoán, số nhập đã dùng
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint payslip_uq unique (tenant_id, payroll_id, employee_id),
    constraint payslip_tenant_id_uq unique (tenant_id, id),
    constraint payslip_payroll_fk foreign key (tenant_id, payroll_id) references hr.payroll (tenant_id, id),
    constraint payslip_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create index payslip_employee_idx on hr.payslip (tenant_id, employee_id);
alter table hr.payslip enable row level security;
alter table hr.payslip force row level security;
create policy payslip_tenant_isolation on hr.payslip
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.payslip from mep_readonly;
create trigger payslip_forbid_change_when_posted
    before insert or update or delete on hr.payslip
    for each row execute function plt.forbid_line_change_when_header_posted('hr.payroll', 'payroll_id');
comment on table hr.payslip is 'Phiếu lương một người của một bảng lương; mỗi lần tính thay cả bộ';

create table hr.payslip_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    payroll_id           uuid          not null,
    payslip_id           uuid          not null,
    line_no              integer       not null check (line_no > 0),
    component_code       varchar(40)   not null,
    name                 varchar(200)  not null,
    kind                 text          not null check (kind in ('EARNING', 'DEDUCTION', 'EMPLOYER_COST')),
    amount               numeric(19,0) not null,
    exempt               numeric(19,0) not null,
    account_code         varchar(20),
    org_unit_id          uuid,                            -- phân xưởng của tiền khoán
    production_order_id  uuid,                            -- lệnh của tiền khoán (mfg, không khóa ngoại)
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint payslip_line_uq unique (tenant_id, payslip_id, line_no),
    constraint payslip_line_payslip_fk foreign key (tenant_id, payslip_id) references hr.payslip (tenant_id, id),
    constraint payslip_line_payroll_fk foreign key (tenant_id, payroll_id) references hr.payroll (tenant_id, id)
);
create index payslip_line_payroll_idx on hr.payslip_line (tenant_id, payroll_id);
alter table hr.payslip_line enable row level security;
alter table hr.payslip_line force row level security;
create policy payslip_line_tenant_isolation on hr.payslip_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.payslip_line from mep_readonly;
create trigger payslip_line_forbid_change_when_posted
    before insert or update or delete on hr.payslip_line
    for each row execute function plt.forbid_line_change_when_header_posted('hr.payroll', 'payroll_id');
comment on table hr.payslip_line is 'Khoản của phiếu lương, theo thứ tự in';

create table hr.payroll_issue (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    payroll_id           uuid          not null,
    line_no              integer       not null check (line_no > 0),
    employee_id          uuid          not null,
    severity             text          not null check (severity in ('ERROR', 'WARNING')),
    message              text          not null,          -- không nêu số tiền
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint payroll_issue_uq unique (tenant_id, payroll_id, line_no),
    constraint payroll_issue_payroll_fk foreign key (tenant_id, payroll_id) references hr.payroll (tenant_id, id),
    constraint payroll_issue_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create index payroll_issue_employee_idx on hr.payroll_issue (tenant_id, employee_id);
alter table hr.payroll_issue enable row level security;
alter table hr.payroll_issue force row level security;
create policy payroll_issue_tenant_isolation on hr.payroll_issue
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.payroll_issue from mep_readonly;
create trigger payroll_issue_forbid_change_when_posted
    before insert or update or delete on hr.payroll_issue
    for each row execute function plt.forbid_line_change_when_header_posted('hr.payroll', 'payroll_id');
comment on table hr.payroll_issue is 'Vấn đề của lần tính: ERROR chặn trình, WARNING thì không';
