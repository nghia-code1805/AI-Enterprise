-- Hóa đơn mua dịch vụ nhận thêm chi phí khác 811 (chi phí thanh lý tài sản, ADR 0070) — module purchasing, schema pur.

alter table pur.supplier_invoice_service_line
    drop constraint supplier_invoice_service_line_account_ck,
    add constraint supplier_invoice_service_line_account_ck check (expense_account ~ '^(627|641|642|811)');
comment on column pur.supplier_invoice_service_line.expense_account is '627…, 641…, 642…, 811…; trống với chi phí mua hàng. Bộ hạch toán kiểm hạch toán được';
