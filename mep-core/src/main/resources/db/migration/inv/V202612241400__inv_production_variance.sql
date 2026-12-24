-- Chênh lệch giá thành vào giá trị tồn (GĐ 3 lát 3b, ADR 0052, thiết kế GĐ 3 mục 9.5) — module inventory, schema inv.
-- Chênh lệch chia theo mặt hàng và kho, không theo dòng phiếu nhập, nên dòng điều chỉnh loại này không trỏ dòng phiếu kho và dòng
-- chứng từ nguồn; hai cột cùng có (điều chỉnh theo hóa đơn mua) hoặc cùng trống (giá thành).

alter table inv.cost_adjustment alter column stock_move_line_id drop not null;
alter table inv.cost_adjustment alter column source_line_id drop not null;
alter table inv.cost_adjustment add constraint cost_adjustment_line_ck
    check ((stock_move_line_id is null) = (source_line_id is null));

create index cost_adjustment_source_doc_idx on inv.cost_adjustment (tenant_id, source_doc_type, source_doc_id);

comment on column inv.cost_adjustment.stock_move_line_id is 'Dòng phiếu nhập được điều chỉnh; trống với chênh lệch giá thành (COSTING_RUN), vốn chia theo mặt hàng và kho';
comment on column inv.cost_adjustment.source_line_id is 'Dòng của chứng từ nguồn, mỗi dòng điều chỉnh một lần; trống với chênh lệch giá thành';
