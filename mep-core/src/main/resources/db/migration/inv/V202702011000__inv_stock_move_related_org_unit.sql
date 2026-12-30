-- Đơn vị thứ hai xem được phiếu kho (ADR 0074, giao diện C2 lát 1): đơn vị của chứng từ nguồn (đơn mua, đơn bán, lệnh sản xuất…),
-- hoặc đơn vị của kho đến với phiếu chuyển kho. Phiếu vẫn thuộc đơn vị của kho đi (org_unit_id): chỉ đơn vị đó xác nhận được.

alter table inv.stock_move add column related_org_unit_id uuid;

comment on column inv.stock_move.related_org_unit_id is
    'Đơn vị của chứng từ nguồn, hoặc của kho đến với phiếu chuyển; người có quyền ở đơn vị này xem được phiếu và lập được phiếu từ nguồn';

-- Điền cho phiếu đã có, của mọi doanh nghiệp. Chủ bảng tạm không chịu RLS và trigger khóa phiếu đã ghi sổ; cột mới không nằm trong nội
-- dung băm của phiếu nên mã băm không đổi. Ngoại lệ một lần của "không join chéo schema": code của inventory không đọc các bảng này.
alter table inv.stock_move no force row level security;
alter table md.warehouse no force row level security;
alter table pur.purchase_order no force row level security;
alter table sal.sales_order no force row level security;
alter table sal.sales_return no force row level security;
alter table mfg.production_order no force row level security;
alter table mnt.maintenance_order no force row level security;
alter table mnt.equipment no force row level security;
alter table inv.stock_move disable trigger user;

update inv.stock_move m set related_org_unit_id = w.org_unit_id
from md.warehouse w where w.tenant_id = m.tenant_id and w.id = m.to_warehouse_id;

update inv.stock_move m set related_org_unit_id = s.org_unit_id
from (
    select tenant_id, id, org_unit_id, 'PURCHASE_ORDER' as doc_type from pur.purchase_order
    union all select tenant_id, id, org_unit_id, 'SALES_ORDER' from sal.sales_order
    union all select tenant_id, id, org_unit_id, 'SALES_RETURN' from sal.sales_return
    union all select tenant_id, id, org_unit_id, 'PRODUCTION_ORDER' from mfg.production_order
    union all
    select o.tenant_id, o.id, e.org_unit_id, 'MAINTENANCE_ORDER'
    from mnt.maintenance_order o join mnt.equipment e on e.tenant_id = o.tenant_id and e.id = o.equipment_id
) s
where s.tenant_id = m.tenant_id and s.id = m.source_doc_id and s.doc_type = m.source_doc_type;

alter table inv.stock_move enable trigger user;
alter table mnt.equipment force row level security;
alter table mnt.maintenance_order force row level security;
alter table mfg.production_order force row level security;
alter table sal.sales_return force row level security;
alter table sal.sales_order force row level security;
alter table pur.purchase_order force row level security;
alter table md.warehouse force row level security;
alter table inv.stock_move force row level security;
