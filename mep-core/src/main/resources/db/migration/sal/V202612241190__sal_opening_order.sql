-- Đơn bán đang dở đầu kỳ (mục 11.1, thiết kế GĐ 2 mục 9 và 20): nhập từ tệp, chỉ phần còn lại, không sinh bút toán.
-- Có opening_ref là đơn đầu kỳ (bỏ kiểm hạn mức công nợ); đơn thường để trống.

alter table sal.sales_order add column opening_ref varchar(50);
alter table sal.sales_order
    add constraint sales_order_opening_ref_ck check (opening_ref is null or length(btrim(opening_ref)) > 0);
-- Một đơn ở sổ cũ chỉ nạp một lần; xóa bản nháp thì nạp lại được.
create unique index sales_order_opening_ref_uq on sal.sales_order (tenant_id, lower(opening_ref)) where opening_ref is not null;
comment on column sal.sales_order.opening_ref is 'Số đơn ở sổ cũ của đơn bán đang dở đầu kỳ; trống là đơn lập trên hệ thống';
