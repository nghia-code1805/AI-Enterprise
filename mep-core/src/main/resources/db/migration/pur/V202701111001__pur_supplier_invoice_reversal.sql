-- Đảo hóa đơn mua (ADR 0068, bổ sung lát 2 mục 3). Phiếu đảo nằm cùng bảng, mang đúng số hóa đơn của hóa đơn gốc.
alter table pur.supplier_invoice drop constraint supplier_invoice_no_reversal_ck;
create unique index supplier_invoice_reversal_uq on pur.supplier_invoice (tenant_id, reversal_of_id) where reversal_of_id is not null;
-- Đảo xong thì nhập lại được đúng số đó, mà chứng từ đã ghi sổ không sửa được để nhả số: kiểm trùng ở service dưới khóa theo nhà cung cấp
-- (TK-134).
drop index pur.supplier_invoice_number_uq;
create index supplier_invoice_number_idx on pur.supplier_invoice
    (tenant_id, supplier_id, lower(coalesce(invoice_series, '')), lower(invoice_no));
