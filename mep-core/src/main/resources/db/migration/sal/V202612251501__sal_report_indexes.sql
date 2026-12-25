-- Chỉ mục cho báo cáo doanh thu và lãi gộp, vốn lọc theo ngày hóa đơn điện tử và ngày giao hàng (GĐ 5 lát 0b, thiết kế GĐ 5 mục 3).

create index invoice_einvoice_date_idx on sal.invoice (tenant_id, einvoice_date) where einvoice_date is not null;
create index sales_return_einvoice_date_idx on sal.sales_return (tenant_id, einvoice_date) where einvoice_date is not null;
create index delivery_line_delivered_on_idx on sal.delivery_line (tenant_id, delivered_on);
