-- Phiếu thu tiền nhà cung cấp hoàn (ADR 0068, bổ sung lát 2b): Nợ quỹ / Có 331.
alter table fin.receipt
    add column supplier_id uuid,           -- id của md.supplier; chỉ có ở phiếu SUPPLIER_REFUND
    drop constraint receipt_kind_ck,
    add constraint receipt_kind_ck check (kind in ('CUSTOMER', 'SALARY_RETURN', 'SUPPLIER_REFUND')),
    add constraint receipt_supplier_ck check ((kind = 'SUPPLIER_REFUND') = (supplier_id is not null));
comment on column fin.receipt.kind is 'Loại phiếu thu: tiền khách hàng (FIN-RCV), lương ngân hàng trả lại (FIN-SAL-RET), nhà cung cấp hoàn tiền (FIN-SUP-REF)';
