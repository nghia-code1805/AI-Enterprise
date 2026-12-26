-- Xuất trả hàng cho nhà cung cấp (ADR 0068, bổ sung lát 2b): thêm một loại phiếu xuất.
alter table inv.stock_move drop constraint stock_move_move_type_check;
alter table inv.stock_move drop constraint stock_move_type_ck;

alter table inv.stock_move add constraint stock_move_move_type_check check (
    move_type in ('PURCHASE', 'SALES_RETURN', 'OPENING', 'PRODUCTION', 'MATERIAL_RETURN', 'PRODUCTION_SCRAP', 'SALES', 'OVERHEAD',
        'PURCHASE_RETURN', 'TRANSFER'));
alter table inv.stock_move add constraint stock_move_type_ck check (
    (direction = 'RECEIPT' and move_type in ('PURCHASE', 'SALES_RETURN', 'OPENING', 'PRODUCTION', 'MATERIAL_RETURN', 'PRODUCTION_SCRAP'))
    or (direction = 'ISSUE' and move_type in ('SALES', 'OVERHEAD', 'PRODUCTION', 'PURCHASE_RETURN'))
    or (direction = 'TRANSFER' and move_type = 'TRANSFER'));
