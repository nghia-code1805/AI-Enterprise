-- Phiếu thu hoàn lương (ADR 0067, đợt bổ sung lát 1b): ngân hàng trả lại tiền lương của một vài người. Loại không đổi sau khi lập.

alter table fin.receipt
    alter column customer_id drop not null,
    add column kind text not null default 'CUSTOMER'
        constraint receipt_kind_ck check (kind in ('CUSTOMER', 'SALARY_RETURN')),
    add constraint receipt_customer_ck check ((kind = 'CUSTOMER') = (customer_id is not null));

comment on column fin.receipt.kind is 'Loại phiếu thu: tiền khách hàng (FIN-RCV) hoặc lương ngân hàng trả lại (FIN-SAL-RET)';

create table fin.receipt_salary_line (
    id              uuid          primary key,
    tenant_id       uuid          not null,
    receipt_id      uuid          not null,
    line_no         integer       not null,
    payout_line_id  uuid          not null,           -- hr.salary_payout_line; tham chiếu logic sang module khác, không khóa ngoại
    payroll_no      varchar(30)   not null,           -- chép lúc lập: số bảng lương
    account_suffix  varchar(4),                       -- chép lúc lập: bốn số cuối tài khoản nhận
    amount          numeric(19,0) not null check (amount > 0),
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint receipt_salary_line_no_ck check (line_no > 0),
    constraint receipt_salary_line_receipt_fk foreign key (tenant_id, receipt_id) references fin.receipt (tenant_id, id)
);
create unique index receipt_salary_line_no_uq on fin.receipt_salary_line (tenant_id, receipt_id, line_no);
create index receipt_salary_line_payout_idx on fin.receipt_salary_line (tenant_id, payout_line_id);
alter table fin.receipt_salary_line enable row level security;
alter table fin.receipt_salary_line force row level security;
create policy receipt_salary_line_tenant_isolation on fin.receipt_salary_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
-- Số tiền ở đây là thực nhận của một người.
revoke select on fin.receipt_salary_line from mep_readonly;
create trigger receipt_salary_line_forbid_change_when_header_posted
    before insert or update or delete on fin.receipt_salary_line
    for each row execute function plt.forbid_line_change_when_header_posted('fin.receipt', 'receipt_id');
comment on table fin.receipt_salary_line is 'Khoản lương bị trả lại mà phiếu thu hoàn lương ghi nhận; không có tên người';
