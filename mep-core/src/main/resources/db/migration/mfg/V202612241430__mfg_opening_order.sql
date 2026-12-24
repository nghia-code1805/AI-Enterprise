-- Lệnh sản xuất đang làm đầu kỳ (mục 11.1, thiết kế GĐ 3 mục 10): nhập từ tệp, chỉ phần còn lại chưa nhập kho.

alter table mfg.production_order add column opening_ref varchar(50);
alter table mfg.production_order
    add constraint production_order_opening_ref_ck check (opening_ref is null or length(btrim(opening_ref)) > 0);
-- Một lệnh ở sổ cũ chỉ nạp một lần; xóa bản nháp thì nạp lại được.
create unique index production_order_opening_ref_uq on mfg.production_order (tenant_id, lower(opening_ref)) where opening_ref is not null;
comment on column mfg.production_order.opening_ref is 'Số lệnh ở sổ cũ của lệnh đang làm đầu kỳ; trống là lệnh lập trên hệ thống';
