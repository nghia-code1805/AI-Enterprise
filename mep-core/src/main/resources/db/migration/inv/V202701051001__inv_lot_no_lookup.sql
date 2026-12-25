-- Tra số lô khi quét mã (GĐ 5 lát 5b): người quét chưa biết mặt hàng, nên chỉ mục (mặt hàng, số lô) có sẵn không dùng được.
create index lot_no_idx on inv.lot (tenant_id, lower(lot_no));
