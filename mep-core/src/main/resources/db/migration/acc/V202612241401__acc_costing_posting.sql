-- Bút toán giá thành MFG-CLOSE (GĐ 3 lát 3b, ADR 0052, thiết kế GĐ 3 mục 9.5 và 9.6) — module accounting, schema acc.
-- COSTING: bút toán của tháng, ngày cuối tháng. COSTING_LATE: phần chênh lệch của hàng đã rời kho sau cuối tháng, ngày duyệt.
-- Mỗi chứng từ giá thành tối đa một bút toán mỗi nguồn.

alter table acc.journal_entry drop constraint journal_entry_source_type_ck;
alter table acc.journal_entry add constraint journal_entry_source_type_ck
    check (source_type in ('MANUAL', 'EVENT', 'OPENING', 'CLOSING', 'COSTING', 'COSTING_LATE'));

create unique index journal_entry_costing_source_uq on acc.journal_entry (tenant_id, source_type, source_doc_type, source_doc_id)
    where source_type in ('COSTING', 'COSTING_LATE');
