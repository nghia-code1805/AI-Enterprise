-- Đơn mua đang dở đầu kỳ (mục 11.1, thiết kế GĐ 2 mục 9 và 20): nhập từ tệp, chỉ phần còn lại, không sinh bút toán.
-- Có opening_ref là đơn đầu kỳ (chỉ phần chưa nhận); đơn thường để trống.

alter table pur.purchase_order add column opening_ref varchar(50);
alter table pur.purchase_order
    add constraint purchase_order_opening_ref_ck check (opening_ref is null or length(btrim(opening_ref)) > 0);
-- Một đơn ở sổ cũ chỉ nạp một lần; xóa bản nháp thì nạp lại được.
create unique index purchase_order_opening_ref_uq on pur.purchase_order (tenant_id, lower(opening_ref)) where opening_ref is not null;
comment on column pur.purchase_order.opening_ref is 'Số đơn ở sổ cũ của đơn mua đang dở đầu kỳ; trống là đơn lập trên hệ thống';
