-- Phiếu kho của lệnh sản xuất (GĐ 3 lát 1, ADR 0051): thêm hai loại nhập (trả nguyên vật liệu, phế liệu thu hồi) và dấu phiếu ngoại lệ.

alter table inv.stock_move drop constraint stock_move_move_type_check;
alter table inv.stock_move drop constraint stock_move_type_ck;

alter table inv.stock_move add constraint stock_move_move_type_check check (
    move_type in ('PURCHASE', 'SALES_RETURN', 'OPENING', 'PRODUCTION', 'MATERIAL_RETURN', 'PRODUCTION_SCRAP', 'SALES', 'OVERHEAD',
        'TRANSFER'));
alter table inv.stock_move add constraint stock_move_type_ck check (
    (direction = 'RECEIPT' and move_type in ('PURCHASE', 'SALES_RETURN', 'OPENING', 'PRODUCTION', 'MATERIAL_RETURN', 'PRODUCTION_SCRAP'))
    or (direction = 'ISSUE' and move_type in ('SALES', 'OVERHEAD', 'PRODUCTION'))
    or (direction = 'TRANSFER' and move_type = 'TRANSFER'));

alter table inv.stock_move add column source_exception boolean not null default false;
alter table inv.stock_move add constraint stock_move_source_exception_ck check (
    not source_exception or (direction = 'ISSUE' and source_doc_id is not null));

comment on column inv.stock_move.source_exception is 'Chứng từ nguồn trả lời lúc trình rằng phiếu là ngoại lệ (xuất vượt định mức của lệnh sản xuất): phiếu đi luồng duyệt STOCK_ISSUE_OVER_NORM';
