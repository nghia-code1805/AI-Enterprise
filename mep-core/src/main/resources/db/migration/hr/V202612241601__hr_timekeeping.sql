-- Thiết lập lương, ngày lễ, vùng lương, ca, bảng công, nghỉ phép (GĐ 4 lát 1, thiết kế GĐ 4 mục 4) — module hr, schema hr.

create table hr.payroll_setting (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    weekly_rest_days     varchar(7)    not null check (weekly_rest_days ~ '^1?2?3?4?5?6?7?$'), -- thứ theo ISO, 1 là thứ Hai, 7 là Chủ nhật
    hours_per_day        numeric(19,4) not null check (hours_per_day > 0 and hours_per_day <= 24),
    standard_days_mode   text          not null check (standard_days_mode in ('CALENDAR', 'FIXED')),
    fixed_standard_days  numeric(19,4) check (fixed_standard_days > 0 and fixed_standard_days <= 31),
    reduced_accident_rate boolean      not null,          -- được đóng quỹ TNLĐ-BNN theo tỷ lệ giảm
    extended_overtime    boolean       not null,          -- đã thông báo làm thêm tới giới hạn năm cao hơn
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint payroll_setting_fixed_days_ck check ((standard_days_mode = 'FIXED') = (fixed_standard_days is not null))
);
create unique index payroll_setting_tenant_uq on hr.payroll_setting (tenant_id);
alter table hr.payroll_setting enable row level security;
alter table hr.payroll_setting force row level security;
create policy payroll_setting_tenant_isolation on hr.payroll_setting
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table hr.payroll_setting is 'Thiết lập chấm công và lương, một dòng mỗi tenant; chưa có dòng thì nghỉ Chủ nhật, 8 giờ, công chuẩn theo lịch';

create table hr.holiday (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    holiday_date         date          not null,
    name                 varchar(200)  not null check (name <> ''),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null
);
create unique index holiday_date_uq on hr.holiday (tenant_id, holiday_date);
alter table hr.holiday enable row level security;
alter table hr.holiday force row level security;
create policy holiday_tenant_isolation on hr.holiday
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table hr.holiday is 'Ngày lễ hưởng nguyên lương, doanh nghiệp nhập mỗi năm (kể cả ngày nghỉ bù)';

create table hr.wage_region (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- md.org_unit; đơn vị không khai thì lấy của cấp trên
    region               varchar(10)   not null check (region in ('I', 'II', 'III', 'IV')), -- khóa vùng của plt.legal_param
    effective_from       date          not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null
);
create unique index wage_region_uq on hr.wage_region (tenant_id, org_unit_id, effective_from);
alter table hr.wage_region enable row level security;
alter table hr.wage_region force row level security;
create policy wage_region_tenant_isolation on hr.wage_region
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table hr.wage_region is 'Vùng lương tối thiểu của đơn vị theo ngày hiệu lực';

create table hr.shift (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    code                 varchar(20)   not null check (code <> ''),
    name                 varchar(200)  not null check (name <> ''),
    start_time           time          not null,
    end_time             time          not null,          -- không sau start_time là ca qua nửa đêm
    break_minutes        integer       not null check (break_minutes >= 0),
    standard_hours       numeric(19,4) not null check (standard_hours > 0 and standard_hours <= 24),
    night_hours          numeric(19,4) not null check (night_hours >= 0), -- phần giờ chuẩn nằm trong 22:00–06:00
    is_default           boolean       not null,
    status               text          not null check (status in ('ACTIVE', 'INACTIVE')),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint shift_night_ck check (night_hours <= standard_hours),
    constraint shift_default_active_ck check (not is_default or status = 'ACTIVE'),
    constraint shift_tenant_id_uq unique (tenant_id, id)
);
create unique index shift_code_uq on hr.shift (tenant_id, lower(code));
create unique index shift_default_uq on hr.shift (tenant_id) where is_default;
alter table hr.shift enable row level security;
alter table hr.shift force row level security;
create policy shift_tenant_isolation on hr.shift
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table hr.shift is 'Ca làm việc';

create table hr.leave_entitlement (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    employee_id          uuid          not null,
    leave_year           integer       not null check (leave_year between 2000 and 2999),
    entitled_days        numeric(19,4) not null check (entitled_days >= 0),
    opening_used_days    numeric(19,4) not null check (opening_used_days >= 0), -- đã nghỉ trước khi dùng MEP
    note                 text,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint leave_entitlement_used_ck check (opening_used_days <= entitled_days),
    constraint leave_entitlement_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create unique index leave_entitlement_uq on hr.leave_entitlement (tenant_id, employee_id, leave_year);
alter table hr.leave_entitlement enable row level security;
alter table hr.leave_entitlement force row level security;
create policy leave_entitlement_tenant_isolation on hr.leave_entitlement
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table hr.leave_entitlement is 'Phép năm của một nhân viên trong một năm; số đã nghỉ tính từ đơn nghỉ ANNUAL đã duyệt';

create table hr.leave_request (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- đơn vị của nhân viên lúc lập
    doc_date             date          not null,          -- ngày lập đơn
    doc_no               varchar(30),                     -- DNP-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status               text          not null default 'DRAFT'
                         check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id       uuid,                            -- đơn bị hủy, nếu đây là đơn hủy
    retention_class      varchar(4)    not null default 'R5' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until      date,
    content_hash         char(64),
    employee_id          uuid          not null,
    leave_type           text          not null check (leave_type in ('ANNUAL', 'PERSONAL', 'UNPAID', 'SOCIAL_INSURANCE')),
    from_date            date          not null,
    to_date              date          not null,
    days                 numeric(19,4) not null check (days > 0),
    reason               text,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint leave_request_dates_ck check (from_date <= to_date),
    -- Phép năm trừ vào số ngày của một năm: đơn vắt qua hai năm phải tách.
    constraint leave_request_year_ck check (leave_type <> 'ANNUAL' or extract(year from from_date) = extract(year from to_date)),
    constraint leave_request_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint leave_request_tenant_id_uq unique (tenant_id, id),
    constraint leave_request_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id),
    constraint leave_request_reversal_fk foreign key (tenant_id, reversal_of_id) references hr.leave_request (tenant_id, id)
);
create unique index leave_request_doc_no_uq on hr.leave_request (tenant_id, doc_no) where doc_no is not null;
create unique index leave_request_reversal_uq on hr.leave_request (tenant_id, reversal_of_id);
create index leave_request_employee_idx on hr.leave_request (tenant_id, employee_id, from_date);
alter table hr.leave_request enable row level security;
alter table hr.leave_request force row level security;
create policy leave_request_tenant_isolation on hr.leave_request
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger leave_request_forbid_delete before delete on hr.leave_request
    for each row execute function plt.forbid_delete_unless_draft();
create trigger leave_request_forbid_change_when_posted before update on hr.leave_request
    for each row execute function plt.forbid_change_when_posted();
create trigger leave_request_forbid_status_regression before update on hr.leave_request
    for each row execute function plt.forbid_status_regression();
comment on table hr.leave_request is 'Đơn nghỉ LEAVE_REQUEST (DNP), dừng ở đã duyệt; đơn hủy trỏ đơn gốc qua reversal_of_id';

create table hr.timesheet (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- đơn vị chấm công
    doc_date             date          not null,          -- ngày lập, thuộc hoặc sau tháng công
    doc_no               varchar(30),                     -- BCC-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status               text          not null default 'DRAFT'
                         check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id       uuid,                            -- bảng công bị đảo, nếu đây là phiếu đảo
    retention_class      varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until      date,
    content_hash         char(64),
    work_month           date          not null check (extract(day from work_month) = 1), -- ngày đầu tháng công
    note                 text,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint timesheet_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint timesheet_tenant_id_uq unique (tenant_id, id),
    constraint timesheet_reversal_fk foreign key (tenant_id, reversal_of_id) references hr.timesheet (tenant_id, id)
);
create unique index timesheet_doc_no_uq on hr.timesheet (tenant_id, doc_no) where doc_no is not null;
create unique index timesheet_reversal_uq on hr.timesheet (tenant_id, reversal_of_id);
create index timesheet_month_idx on hr.timesheet (tenant_id, work_month, org_unit_id);
alter table hr.timesheet enable row level security;
alter table hr.timesheet force row level security;
create policy timesheet_tenant_isolation on hr.timesheet
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger timesheet_forbid_delete before delete on hr.timesheet
    for each row execute function plt.forbid_delete_unless_draft();
create trigger timesheet_forbid_change_when_posted before update on hr.timesheet
    for each row execute function plt.forbid_change_when_posted();
create trigger timesheet_forbid_status_regression before update on hr.timesheet
    for each row execute function plt.forbid_status_regression();
comment on table hr.timesheet is 'Bảng công TIMESHEET (BCC) của một đơn vị trong một tháng; duyệt đủ cấp là POSTED, không bút toán';

create table hr.timesheet_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    timesheet_id         uuid          not null,
    employee_id          uuid          not null,
    work_date            date          not null,
    day_type             text          not null check (day_type in ('NORMAL', 'REST', 'HOLIDAY')), -- suy từ lịch lúc lưu, xét lại lúc trình và duyệt
    shift_id             uuid,
    work_hours           numeric(19,4) not null check (work_hours >= 0),           -- giờ thường
    night_hours          numeric(19,4) not null check (night_hours >= 0),          -- phần giờ thường làm ban đêm
    overtime_day_hours   numeric(19,4) not null check (overtime_day_hours >= 0),
    overtime_night_hours numeric(19,4) not null check (overtime_night_hours >= 0),
    leave_type           text          check (leave_type in ('ANNUAL', 'PERSONAL', 'UNPAID', 'SOCIAL_INSURANCE', 'HOLIDAY')),
    leave_days           numeric(19,4) not null check (leave_days >= 0 and leave_days <= 1),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint timesheet_line_night_ck check (night_hours <= work_hours),
    constraint timesheet_line_day_ck check (work_hours + overtime_day_hours + overtime_night_hours <= 24),
    constraint timesheet_line_normal_day_ck check (day_type = 'NORMAL' or work_hours = 0),
    constraint timesheet_line_leave_ck check ((leave_type is not null) = (leave_days > 0)),
    constraint timesheet_line_timesheet_fk foreign key (tenant_id, timesheet_id) references hr.timesheet (tenant_id, id),
    constraint timesheet_line_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id),
    constraint timesheet_line_shift_fk foreign key (tenant_id, shift_id) references hr.shift (tenant_id, id)
);
create unique index timesheet_line_day_uq on hr.timesheet_line (tenant_id, timesheet_id, employee_id, work_date);
create index timesheet_line_employee_idx on hr.timesheet_line (tenant_id, employee_id, work_date);
create index timesheet_line_shift_idx on hr.timesheet_line (tenant_id, shift_id);
alter table hr.timesheet_line enable row level security;
alter table hr.timesheet_line force row level security;
create policy timesheet_line_tenant_isolation on hr.timesheet_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger timesheet_line_forbid_change_when_header_posted
    before insert or update or delete on hr.timesheet_line
    for each row execute function plt.forbid_line_change_when_header_posted('hr.timesheet', 'timesheet_id');
comment on table hr.timesheet_line is 'Dòng bảng công: một nhân viên, một ngày';
