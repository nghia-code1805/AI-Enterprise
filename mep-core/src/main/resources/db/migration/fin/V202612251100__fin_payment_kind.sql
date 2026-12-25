-- Phiếu chi có thêm loại (ADR 0059): trả lương, tạm ứng lương, nộp bảo hiểm, nộp thuế TNCN. Loại không đổi sau khi lập.
-- payable_id là id của hr.salary_payout hoặc hr.salary_advance, tham chiếu logic sang module khác nên không khóa ngoại.

alter table fin.payment
    alter column supplier_id drop not null,
    add column kind                   text         not null default 'SUPPLIER'
        constraint payment_kind_ck check (kind in ('SUPPLIER', 'SALARY', 'SALARY_ADVANCE', 'INSURANCE', 'INCOME_TAX')),
    add column payable_id             uuid,                  -- đợt chi lương hoặc tạm ứng được trả
    add column period_month           date
        constraint payment_period_month_ck check (extract(day from period_month) = 1), -- tháng lương của khoản nộp
    add column late_reason            varchar(500),          -- lý do chi lương ngoài tháng trả dự kiến
    add column social_insurance       numeric(19,0) check (social_insurance >= 0),
    add column health_insurance       numeric(19,0) check (health_insurance >= 0),
    add column unemployment_insurance numeric(19,0) check (unemployment_insurance >= 0),
    add column union_fee              numeric(19,0) check (union_fee >= 0),
    add column income_tax             numeric(19,0) check (income_tax >= 0),
    add constraint payment_supplier_ck check (
        (kind = 'SUPPLIER') = (supplier_id is not null)
        and (kind = 'SUPPLIER' or supplier_bank_account_id is null)),
    add constraint payment_payable_ck check ((kind in ('SALARY', 'SALARY_ADVANCE')) = (payable_id is not null)),
    add constraint payment_contribution_ck check (
        (kind in ('INSURANCE', 'INCOME_TAX')) = (period_month is not null)
        and num_nonnulls(social_insurance, health_insurance, unemployment_insurance, union_fee, income_tax)
            = case when kind in ('INSURANCE', 'INCOME_TAX') then 5 else 0 end
        and (period_month is null
            or social_insurance + health_insurance + unemployment_insurance + union_fee + income_tax = amount)),
    add constraint payment_late_reason_ck check (late_reason is null or kind = 'SALARY');

create index payment_payable_idx on fin.payment (tenant_id, payable_id) where payable_id is not null;

comment on column fin.payment.kind is 'Loại phiếu chi: trả nhà cung cấp (FIN-PAY) hoặc bốn loại chi lương, bảo hiểm, thuế (FIN-SAL)';
