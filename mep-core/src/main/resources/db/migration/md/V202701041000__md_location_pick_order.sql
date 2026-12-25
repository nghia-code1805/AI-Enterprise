-- Thứ tự đi lấy hàng của vị trí (GĐ 5 lát 5, TK-73): đường đi trong kho ít khi trùng thứ tự mã.

alter table md.location add column pick_order integer
    constraint location_pick_order_ck check (pick_order between 0 and 1000000);

comment on column md.location.pick_order is 'Thứ tự đi lấy hàng, số nhỏ trước; trống thì đứng sau, xếp theo mã';
