-- Thẻ TSCĐ tạo từ sự kiện nghiệp vụ (hóa đơn mua tài sản FA-ACQ, thiết kế GĐ 2 D-17) nhớ chứng từ nguồn của nó. Một hóa đơn có thể sinh
-- nhiều thẻ nên không duy nhất.
alter table acc.fixed_asset
    add column source_doc_type varchar(30),
    add column source_doc_id   uuid;
alter table acc.fixed_asset
    add constraint fixed_asset_source_ck check ((source_doc_type is null) = (source_doc_id is null)),
    add constraint fixed_asset_one_origin_ck check (acquisition_id is null or source_doc_id is null);
create index fixed_asset_source_idx on acc.fixed_asset (tenant_id, source_doc_id) where source_doc_id is not null;
comment on column acc.fixed_asset.source_doc_id is 'Chứng từ của module khác sinh ra thẻ (hóa đơn mua tài sản); id không khóa ngoại chéo schema';
