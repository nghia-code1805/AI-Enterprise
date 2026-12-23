-- Thẻ chi phí chờ phân bổ tạo từ sự kiện nghiệp vụ (xuất CCDC dùng nhiều kỳ, INV-OH; thiết kế GĐ 2 D-17) nhớ chứng từ nguồn của nó.
alter table acc.deferred_expense
    add column source_doc_type varchar(30),
    add column source_doc_id   uuid;
alter table acc.deferred_expense
    add constraint deferred_expense_source_ck check ((source_doc_type is null) = (source_doc_id is null)),
    add constraint deferred_expense_one_origin_ck check (recognition_id is null or source_doc_id is null);
create index deferred_expense_source_idx on acc.deferred_expense (tenant_id, source_doc_id) where source_doc_id is not null;
comment on column acc.deferred_expense.source_doc_id is 'Chứng từ của module khác sinh ra thẻ (phiếu xuất kho dùng chung); id không khóa ngoại chéo schema';
