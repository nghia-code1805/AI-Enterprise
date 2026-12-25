-- Tạm ứng, đợt chi lương, số đã nộp bảo hiểm và thuế (GĐ 4 lát 5, thiết kế GĐ 4 mục 8, ADR 0059).
-- payment_id là id của fin.payment, tham chiếu logic sang module khác nên không khóa ngoại.

create table hr.salary_advance (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- pháp nhân
    doc_date             date          not null,
    doc_no               varchar(30),                     -- TUL-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status               text          not null default 'DRAFT'
                         check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id       uuid,                            -- cột của khung chứng từ; tạm ứng không có phiếu đảo
    retention_class      varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until      date,
    content_hash         char(64),
    method               text          not null check (method in ('BANK', 'CASH')),
    note                 text,
    payment_id           uuid,                            -- phiếu chi đang giữ hoặc đã chi khoản này
    paid_on              date,                            -- ngày chi; trống là chưa chi
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint salary_advance_paid_ck check (paid_on is null or payment_id is not null),
    constraint salary_advance_payment_ck check (payment_id is null or status = 'APPROVED'),
    constraint salary_advance_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint salary_advance_tenant_id_uq unique (tenant_id, id),
    constraint salary_advance_reversal_fk foreign key (tenant_id, reversal_of_id) references hr.salary_advance (tenant_id, id)
);
create unique index salary_advance_doc_no_uq on hr.salary_advance (tenant_id, doc_no) where doc_no is not null;
create unique index salary_advance_reversal_uq on hr.salary_advance (tenant_id, reversal_of_id);
create index salary_advance_date_idx on hr.salary_advance (tenant_id, doc_date);
alter table hr.salary_advance enable row level security;
alter table hr.salary_advance force row level security;
create policy salary_advance_tenant_isolation on hr.salary_advance
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.salary_advance from mep_readonly;
create trigger salary_advance_forbid_delete before delete on hr.salary_advance
    for each row execute function plt.forbid_delete_unless_draft();
create trigger salary_advance_forbid_change_when_posted before update on hr.salary_advance
    for each row execute function plt.forbid_change_when_posted();
create trigger salary_advance_forbid_status_regression before update on hr.salary_advance
    for each row execute function plt.forbid_status_regression();
comment on table hr.salary_advance is 'Tạm ứng lương SALARY_ADVANCE (TUL), dừng ở đã duyệt; tiền ra bằng phiếu chi, bảng lương tự trừ';

create table hr.salary_advance_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    salary_advance_id    uuid          not null,
    employee_id          uuid          not null,
    amount               numeric(19,0) not null check (amount > 0),
    note                 varchar(500),
    bank_account_id      uuid,                            -- bản chụp tài khoản nhận, chép lúc trình phiếu chi
    bank_name            varchar(200),
    account_no           varchar(50),
    account_holder       varchar(200),
    account_changed_at   timestamptz,
    deducted_payroll_id  uuid,                            -- bảng lương đã trừ khoản này (không khóa ngoại, như payroll_id của đợt chi); trống là chưa trừ
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint salary_advance_line_uq unique (tenant_id, salary_advance_id, employee_id),
    constraint salary_advance_line_account_ck check (
        num_nonnulls(bank_account_id, bank_name, account_no, account_holder, account_changed_at) in (0, 5)),
    constraint salary_advance_line_advance_fk
        foreign key (tenant_id, salary_advance_id) references hr.salary_advance (tenant_id, id),
    constraint salary_advance_line_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create index salary_advance_line_employee_idx on hr.salary_advance_line (tenant_id, employee_id);
create index salary_advance_line_payroll_idx on hr.salary_advance_line (tenant_id, deducted_payroll_id);
alter table hr.salary_advance_line enable row level security;
alter table hr.salary_advance_line force row level security;
create policy salary_advance_line_tenant_isolation on hr.salary_advance_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.salary_advance_line from mep_readonly;
create trigger salary_advance_line_forbid_change_when_posted
    before insert or update or delete on hr.salary_advance_line
    for each row execute function plt.forbid_line_change_when_header_posted('hr.salary_advance', 'salary_advance_id');
comment on table hr.salary_advance_line is 'Số tạm ứng của một người';

create table hr.salary_payout (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- pháp nhân của bảng lương
    payroll_id           uuid          not null,          -- hr.payroll; không khóa ngoại vì không phải dòng của bảng lương (đổi sau khi bảng lương ghi sổ)
    method               text          not null check (method in ('BANK', 'CASH')),
    status               text          not null check (status in ('OPEN', 'CLAIMED', 'PAID', 'CANCELLED')),
    headcount            integer       not null check (headcount > 0),
    total                numeric(19,0) not null check (total > 0),
    note                 text,
    payment_id           uuid,                            -- phiếu chi đang giữ hoặc đã chi đợt này
    paid_on              date,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint salary_payout_payment_ck check ((payment_id is not null) = (status in ('CLAIMED', 'PAID'))),
    constraint salary_payout_paid_ck check ((paid_on is not null) = (status = 'PAID')),
    constraint salary_payout_tenant_id_uq unique (tenant_id, id)
);
create index salary_payout_payroll_idx on hr.salary_payout (tenant_id, payroll_id);
create index salary_payout_status_idx on hr.salary_payout (tenant_id, status);
alter table hr.salary_payout enable row level security;
alter table hr.salary_payout force row level security;
create policy salary_payout_tenant_isolation on hr.salary_payout
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.salary_payout from mep_readonly;
comment on table hr.salary_payout is 'Đợt chi lương của một bảng lương, một cách trả; tiền ra bằng một phiếu chi. Không phải chứng từ';

create table hr.salary_payout_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    salary_payout_id     uuid          not null,
    payroll_id           uuid          not null,          -- hr.payroll; không khóa ngoại vì không phải dòng của bảng lương (đổi sau khi bảng lương ghi sổ)
    line_no              integer       not null check (line_no > 0),
    employee_id          uuid          not null,
    amount               numeric(19,0) not null check (amount > 0), -- thực nhận trên phiếu lương
    status               text          not null check (status in ('ACTIVE', 'CANCELLED', 'RETURNED')),
    bank_account_id      uuid,                            -- bản chụp tài khoản nhận lúc lập đợt chi
    bank_name            varchar(200),
    account_no           varchar(50),
    account_holder       varchar(200),
    account_changed_at   timestamptz,
    returned_on          date,                            -- ngày ngân hàng trả lại tiền
    return_reason        varchar(500)  check (length(return_reason) >= 10),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint salary_payout_line_uq unique (tenant_id, salary_payout_id, line_no),
    constraint salary_payout_line_tenant_id_uq unique (tenant_id, id),
    constraint salary_payout_line_account_ck check (
        num_nonnulls(bank_account_id, bank_name, account_no, account_holder, account_changed_at) in (0, 5)),
    constraint salary_payout_line_returned_ck check (
        (status = 'RETURNED') = (returned_on is not null) and (status = 'RETURNED') = (return_reason is not null)),
    constraint salary_payout_line_payout_fk foreign key (tenant_id, salary_payout_id) references hr.salary_payout (tenant_id, id),
    constraint salary_payout_line_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
-- Mỗi người trên một bảng lương chỉ nằm trong một đợt còn hiệu lực: chặn trả hai lần.
create unique index salary_payout_line_person_uq on hr.salary_payout_line (tenant_id, payroll_id, employee_id)
    where status = 'ACTIVE';
create index salary_payout_line_employee_idx on hr.salary_payout_line (tenant_id, employee_id);
alter table hr.salary_payout_line enable row level security;
alter table hr.salary_payout_line force row level security;
create policy salary_payout_line_tenant_isolation on hr.salary_payout_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.salary_payout_line from mep_readonly;
comment on table hr.salary_payout_line is 'Một người của đợt chi';

create table hr.contribution_payment (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- pháp nhân
    pay_month            date          not null check (extract(day from pay_month) = 1),
    social_insurance     numeric(19,0) not null check (social_insurance >= 0),
    health_insurance     numeric(19,0) not null check (health_insurance >= 0),
    unemployment_insurance numeric(19,0) not null check (unemployment_insurance >= 0),
    union_fee            numeric(19,0) not null check (union_fee >= 0),
    income_tax           numeric(19,0) not null check (income_tax >= 0),
    payment_id           uuid          not null,
    paid_on              date          not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint contribution_payment_amount_ck check (
        social_insurance + health_insurance + unemployment_insurance + union_fee + income_tax > 0),
    constraint contribution_payment_payment_uq unique (tenant_id, payment_id)
);
create index contribution_payment_month_idx on hr.contribution_payment (tenant_id, org_unit_id, pay_month);
alter table hr.contribution_payment enable row level security;
alter table hr.contribution_payment force row level security;
create policy contribution_payment_tenant_isolation on hr.contribution_payment
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.contribution_payment from mep_readonly;
revoke update, delete on hr.contribution_payment from mep_app;
create trigger contribution_payment_append_only before update or delete on hr.contribution_payment
    for each row execute function plt.append_only();
create trigger contribution_payment_forbid_truncate before truncate on hr.contribution_payment
    for each statement execute function plt.append_only();
comment on table hr.contribution_payment is 'Số bảo hiểm, kinh phí công đoàn, thuế TNCN đã nộp theo pháp nhân và tháng lương (chỉ thêm)';

-- Hoãn trừ tạm ứng của một người sang tháng sau; dòng chỉ hoãn thì để trống việc đóng bảo hiểm.
alter table hr.payroll_override
    alter column contribute drop not null,
    add column defer_advance boolean not null default false,
    add constraint payroll_override_content_ck check (contribute is not null or defer_advance);
