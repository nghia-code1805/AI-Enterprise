-- Phiếu chi nộp thuế (ADR 0071, đợt bổ sung lát 5a): Nợ tài khoản thuế của từng dòng / Có quỹ.
alter table fin.payment
    drop constraint payment_kind_ck,
    add constraint payment_kind_ck
        check (kind in ('SUPPLIER', 'SALARY', 'SALARY_ADVANCE', 'INSURANCE', 'INCOME_TAX', 'CUSTOMER_REFUND', 'TAX'));
comment on column fin.payment.kind is 'Loại phiếu chi: trả nhà cung cấp (FIN-PAY), bốn loại chi lương, bảo hiểm, thuế TNCN (FIN-SAL), trả tiền khách hàng (FIN-CUS-REF), nộp thuế khác (FIN-TAX)';

create table fin.payment_tax_line (
    id            uuid          primary key,
    tenant_id     uuid          not null,
    payment_id    uuid          not null,
    line_no       integer       not null,
    tax_type      text          not null
                  check (tax_type in ('VAT', 'VAT_IMPORT', 'CORPORATE_INCOME', 'EXCISE', 'CUSTOMS', 'NATURAL_RESOURCE', 'LAND', 'ENVIRONMENT', 'OTHER', 'FEE')),
    account_code  varchar(20)   not null,           -- số hiệu tài khoản thuế ở sổ cái, chép vào sự kiện
    period        varchar(7)    not null,           -- 2026-06, 2026-Q2 hoặc 2026
    amount        numeric(19,0) not null check (amount > 0),
    version       bigint        not null,
    created_at    timestamptz   not null,
    created_by    uuid          not null,
    updated_at    timestamptz   not null,
    updated_by    uuid          not null,
    constraint payment_tax_line_no_ck check (line_no > 0),
    constraint payment_tax_line_account_ck check (account_code like '333%'),
    constraint payment_tax_line_period_ck check (period ~ '^[0-9]{4}(-(0[1-9]|1[0-2]|Q[1-4]))?$'),
    constraint payment_tax_line_payment_fk foreign key (tenant_id, payment_id) references fin.payment (tenant_id, id)
);
create unique index payment_tax_line_no_uq on fin.payment_tax_line (tenant_id, payment_id, line_no);
create index payment_tax_line_account_idx on fin.payment_tax_line (tenant_id, account_code);
alter table fin.payment_tax_line enable row level security;
alter table fin.payment_tax_line force row level security;
create policy payment_tax_line_tenant_isolation on fin.payment_tax_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger payment_tax_line_forbid_change_when_header_posted
    before insert or update or delete on fin.payment_tax_line
    for each row execute function plt.forbid_line_change_when_header_posted('fin.payment', 'payment_id');
comment on table fin.payment_tax_line is 'Dòng của phiếu chi nộp thuế: loại thuế, tài khoản, kỳ thuế và số nộp';
