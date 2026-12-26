-- Thẻ tài sản cố định của hóa đơn mua bị đảo thì "đã hủy", không xóa (ADR 0068, bổ sung lát 2 TK-135).
alter table acc.fixed_asset
    add column status        varchar(20) not null default 'ACTIVE',
    add column cancelled_on  date,
    add column cancel_doc_id uuid;
alter table acc.fixed_asset
    add constraint fixed_asset_status_ck check (status in ('ACTIVE', 'CANCELLED')),
    add constraint fixed_asset_cancelled_ck check ((status = 'CANCELLED') = (cancelled_on is not null)
        and (cancelled_on is null) = (cancel_doc_id is null)),
    add constraint fixed_asset_cancelled_depreciation_ck
        check (status <> 'CANCELLED' or accumulated_depreciation = opening_accumulated);
comment on column acc.fixed_asset.status is 'ACTIVE: đang dùng, vào bảng khấu hao; CANCELLED: hóa đơn mua sinh ra thẻ đã bị đảo';
comment on column acc.fixed_asset.cancel_doc_id is 'Hóa đơn đảo đã hủy thẻ; id không khóa ngoại chéo schema';
