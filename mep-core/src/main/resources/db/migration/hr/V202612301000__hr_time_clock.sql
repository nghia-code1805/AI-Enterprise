-- Máy chấm công, thẻ, phân ca và lượt quẹt (GĐ 5 lát 3a, ADR 0062, thiết kế lát 3 mục 2) — module hr, schema hr.
-- Không có cột nào chứa được dữ liệu sinh trắc. Lượt quẹt và thẻ là dữ liệu cá nhân: role báo cáo mep_readonly không đọc.

alter table hr.shift add column break_start time;
alter table hr.shift add constraint shift_break_start_ck check (break_start is null or break_minutes > 0);
comment on column hr.shift.break_start is 'Giờ bắt đầu nghỉ giữa ca; ca có nghỉ mà để trống thì không suy ra công từ lượt quẹt được';

create table hr.time_clock (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    code                 varchar(50)   not null check (code <> ''),
    name                 varchar(200)  not null check (name <> ''),
    location             varchar(200),
    status               text          not null check (status in ('ACTIVE', 'INACTIVE')),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint time_clock_tenant_id_uq unique (tenant_id, id)
);
create unique index time_clock_code_uq on hr.time_clock (tenant_id, lower(code));
alter table hr.time_clock enable row level security;
alter table hr.time_clock force row level security;
create policy time_clock_tenant_isolation on hr.time_clock
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on hr.time_clock from mep_app;
comment on table hr.time_clock is 'Máy chấm công (ADR 0062); mã không đổi, không xóa, ngừng dùng bằng trạng thái';

create table hr.time_card (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    card_no              varchar(50)   not null check (card_no ~ '^[A-Z0-9._-]+$'),   -- chữ hoa, giữ số 0 ở đầu
    employee_id          uuid          not null,
    valid_from           date          not null,
    valid_to             date,                             -- ngày cuối còn hiệu lực; trống là chưa đóng
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint time_card_period_ck check (valid_to is null or valid_to >= valid_from),
    constraint time_card_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create unique index time_card_no_from_uq on hr.time_card (tenant_id, card_no, valid_from);
create index time_card_employee_idx on hr.time_card (tenant_id, employee_id, valid_from);
alter table hr.time_card enable row level security;
alter table hr.time_card force row level security;
create policy time_card_tenant_isolation on hr.time_card
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.time_card from mep_readonly;
comment on table hr.time_card is 'Thẻ chấm công của nhân viên theo khoảng ngày; một mã thẻ một ngày chỉ thuộc một người, kiểm ở service dưới khóa theo tenant';

create table hr.shift_assignment (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    employee_id          uuid          not null,
    shift_id             uuid          not null,
    from_date            date          not null,
    to_date              date,                             -- ngày cuối; trống là tới khi có thay đổi
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint shift_assignment_period_ck check (to_date is null or to_date >= from_date),
    constraint shift_assignment_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id),
    constraint shift_assignment_shift_fk foreign key (tenant_id, shift_id) references hr.shift (tenant_id, id)
);
create unique index shift_assignment_from_uq on hr.shift_assignment (tenant_id, employee_id, from_date);
create index shift_assignment_shift_idx on hr.shift_assignment (tenant_id, shift_id);
alter table hr.shift_assignment enable row level security;
alter table hr.shift_assignment force row level security;
create policy shift_assignment_tenant_isolation on hr.shift_assignment
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
comment on table hr.shift_assignment is 'Phân ca: ca của một nhân viên trong một khoảng ngày; không có dòng thì theo ca mặc định. Một người một ngày tối đa một dòng, kiểm ở service';

create table hr.time_punch (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    source               text          not null check (source in ('DEVICE', 'FILE', 'MANUAL')),
    time_clock_id        uuid,
    card_no              varchar(50)   check (card_no ~ '^[A-Z0-9._-]+$'),
    employee_id          uuid,                             -- chỉ lượt nhập tay; lượt của máy tra người qua hr.time_card
    punched_at           timestamptz   not null,
    reason               varchar(500),                     -- lý do bổ sung lượt
    voided_at            timestamptz,
    voided_by            uuid,
    void_reason          varchar(500),
    created_at           timestamptz   not null,
    created_by           uuid,                             -- trống khi máy tự gửi
    constraint time_punch_manual_ck check (
        (source = 'MANUAL' and employee_id is not null and reason is not null and time_clock_id is null and card_no is null)
        or (source <> 'MANUAL' and employee_id is null and reason is null and time_clock_id is not null and card_no is not null)),
    constraint time_punch_author_ck check ((source = 'DEVICE') = (created_by is null)),
    constraint time_punch_void_ck check (
        (voided_at is null and voided_by is null and void_reason is null)
        or (voided_at is not null and voided_by is not null and void_reason is not null)),
    constraint time_punch_clock_fk foreign key (tenant_id, time_clock_id) references hr.time_clock (tenant_id, id),
    constraint time_punch_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
-- Máy gửi lại hoặc nạp lại tệp không sinh dòng trùng; lượt nhập tay có hai cột đầu trống nên không vướng.
create unique index time_punch_once_uq on hr.time_punch (tenant_id, time_clock_id, card_no, punched_at);
create index time_punch_card_idx on hr.time_punch (tenant_id, card_no, punched_at);
create index time_punch_employee_idx on hr.time_punch (tenant_id, employee_id, punched_at);
create index time_punch_at_idx on hr.time_punch (tenant_id, punched_at);
alter table hr.time_punch enable row level security;
alter table hr.time_punch force row level security;
create policy time_punch_tenant_isolation on hr.time_punch
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
-- Lượt quẹt không sửa, không xóa: chỉ ba cột loại bỏ cấp quyền sửa.
revoke update, delete, truncate on hr.time_punch from mep_app;
grant update (voided_at, voided_by, void_reason) on hr.time_punch to mep_app;
revoke select on hr.time_punch from mep_readonly;
comment on table hr.time_punch is 'Lượt quẹt thẻ (ADR 0062): dữ liệu gốc, chỉ thêm; lượt sai thì loại kèm lý do. Không chứa dữ liệu sinh trắc';
