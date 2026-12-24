-- Ngày nhận hàng dự kiến của dòng đơn mua (GĐ 3 lát 4, TK-9): MRP cần biết hàng về khi nào.

alter table pur.purchase_order_line add column expected_date date;

comment on column pur.purchase_order_line.expected_date is 'Ngày nhận hàng dự kiến; trống thì MRP coi như hàng về ngay';
