-- Phiếu chi trả tiền cho khách hàng (ADR 0069, đợt bổ sung lát 3a): Nợ 131 / Có quỹ. Mỗi dòng của phiếu trỏ một khoản doanh nghiệp đang nợ khách.
alter table fin.payment
    add column customer_id              uuid,          -- id của md.customer; chỉ có ở phiếu CUSTOMER_REFUND
    add column customer_bank_account_id uuid,          -- id của md.customer_bank_account
    drop constraint payment_kind_ck,
    add constraint payment_kind_ck check (kind in ('SUPPLIER', 'SALARY', 'SALARY_ADVANCE', 'INSURANCE', 'INCOME_TAX', 'CUSTOMER_REFUND')),
    add constraint payment_customer_ck check (
        (kind = 'CUSTOMER_REFUND') = (customer_id is not null)
        and (kind = 'CUSTOMER_REFUND' or customer_bank_account_id is null)),
    drop constraint payment_snapshot_ck,
    add constraint payment_snapshot_ck check (
        num_nonnulls(supplier_bank_account_id, customer_bank_account_id, payee_bank_name, payee_account_no, payee_account_holder,
            payee_changed_at) in (0, 5));
create index payment_customer_idx on fin.payment (tenant_id, customer_id) where customer_id is not null;
create index payment_line_settle_doc_idx on fin.payment_line (tenant_id, settle_doc_id);
comment on column fin.payment.kind is 'Loại phiếu chi: trả nhà cung cấp (FIN-PAY), bốn loại chi lương, bảo hiểm, thuế (FIN-SAL), trả tiền khách hàng (FIN-CUS-REF)';
