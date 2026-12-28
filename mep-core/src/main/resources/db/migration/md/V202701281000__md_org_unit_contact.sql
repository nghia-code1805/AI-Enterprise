-- Địa chỉ, điện thoại của pháp nhân và chi nhánh (giao diện C1 lát 2, LO-13): in trên sổ kế toán, chứng từ và gửi kèm hóa đơn điện tử.

alter table md.org_unit
    add column address varchar(500),
    add column phone   varchar(50),
    add constraint org_unit_contact_ck
        check (unit_type in ('LEGAL_ENTITY', 'BRANCH') or (address is null and phone is null));

comment on column md.org_unit.address is 'Địa chỉ in trên sổ, chứng từ và hóa đơn; chỉ khai ở pháp nhân và chi nhánh, trống khi chưa khai';
comment on column md.org_unit.phone is 'Điện thoại in trên chứng từ; chỉ khai ở pháp nhân và chi nhánh, trống khi chưa khai';
