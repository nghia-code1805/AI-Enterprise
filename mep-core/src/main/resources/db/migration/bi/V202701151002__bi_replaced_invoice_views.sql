-- Hóa đơn thay thế trên báo cáo doanh thu và phần đã giao chưa lên hóa đơn (ADR 0069, đợt bổ sung lát 3b): thay hai view, cột giữ nguyên.

create or replace view bi.sales_line with (security_invoker = true) as
-- Hóa đơn bán: giá vốn của dòng giao hàng chia theo số lên hóa đơn.
select l.tenant_id, i.einvoice_date as entry_date, 'INVOICE'::text as source, i.org_unit_id, i.customer_id, l.item_id, l.quantity,
    l.amount as revenue, 0::numeric as reduction, d.cost_amount * l.quantity / d.base_quantity as cost
from sal.invoice i
    join sal.invoice_line l on l.tenant_id = i.tenant_id and l.invoice_id = i.id
    join sal.delivery_line d on d.tenant_id = l.tenant_id and d.id = l.delivery_line_id
where i.status = 'POSTED'
union all
-- Hóa đơn bị thay thế: ngược dấu cả số lượng, doanh thu, giá vốn ở ngày hóa đơn mới (ADR 0069), nên tháng cũ không đổi.
select l.tenant_id, i.einvoice_date, 'INVOICE', o.org_unit_id, o.customer_id, l.item_id, -l.quantity, -l.amount, 0,
    -d.cost_amount * l.quantity / d.base_quantity
from sal.invoice i
    join sal.invoice o on o.tenant_id = i.tenant_id and o.id = i.replaces_id
    join sal.invoice_line l on l.tenant_id = o.tenant_id and l.invoice_id = o.id
    join sal.delivery_line d on d.tenant_id = l.tenant_id and d.id = l.delivery_line_id
where i.status = 'POSTED'
union all
-- Hàng trả lại và giảm giá: giá vốn chỉ giảm khi hàng đã về kho, tính cùng ngày với doanh thu bị trừ (TK-5).
select l.tenant_id, r.einvoice_date, r.kind, r.org_unit_id, r.customer_id, l.item_id, -coalesce(l.quantity, 0), 0, l.amount,
    -coalesce((select sum(b.cost_amount) from sal.return_receipt_line b
        where b.tenant_id = l.tenant_id and b.sales_return_id = r.id and b.sales_return_line_id = l.id and not b.reversed), 0)
from sal.sales_return r
    join sal.sales_return_line l on l.tenant_id = r.tenant_id and l.sales_return_id = r.id
where r.status = 'POSTED'
union all
-- Hóa đơn mua lệch giá, nhà cung cấp giảm giá: phần của hàng đã xuất vào thẳng 632. Phiếu đảo tự mang dấu ngược.
select a.tenant_id, a.adjusted_on, 'PRICE_ADJUSTMENT', w.org_unit_id, null, a.item_id, 0, 0, 0, a.issued_amount
from inv.cost_adjustment a
    left join pur.supplier_invoice s on a.source_doc_type = 'SUPPLIER_INVOICE' and s.tenant_id = a.tenant_id and s.id = a.source_doc_id
    left join pur.supplier_credit_note n on a.source_doc_type = 'SUPPLIER_CREDIT_NOTE' and n.tenant_id = a.tenant_id and n.id = a.source_doc_id
    join md.warehouse w on w.tenant_id = a.tenant_id and w.id = a.warehouse_id
where (s.status = 'POSTED' or n.status = 'POSTED') and a.issued_amount <> 0
union all
-- Trả hàng nhà cung cấp: giá xuất kho lệch giá tạm của lần nhận.
select l.tenant_id, l.returned_on, 'PRICE_ADJUSTMENT', l.org_unit_id, null, l.item_id, 0, 0, 0, l.cost_amount - l.provisional_amount
from pur.purchase_return_line l
where l.cost_amount <> l.provisional_amount
union all
select l.tenant_id, m.doc_date, 'PRICE_ADJUSTMENT', l.org_unit_id, null, l.item_id, 0, 0, 0, l.provisional_amount - l.cost_amount
from pur.purchase_return_line l
    join inv.stock_move m on m.tenant_id = l.tenant_id and m.reversal_of_id = l.stock_move_id
where l.reversed and m.status = 'POSTED' and l.cost_amount <> l.provisional_amount
union all
-- Giảm công nợ do trả hàng: giá hóa đơn lệch giá tạm.
select l.tenant_id, n.doc_date, 'PRICE_ADJUSTMENT', n.org_unit_id, null, l.item_id, 0, 0, 0,
    case when n.reversal_of_id is null then l.provisional_amount - l.amount else l.amount - l.provisional_amount end
from pur.supplier_credit_note n
    join pur.supplier_credit_note_line l on l.tenant_id = n.tenant_id and l.supplier_credit_note_id = n.id
where n.kind = 'RETURN' and n.status = 'POSTED' and l.provisional_amount <> l.amount
union all
-- Chênh lệch giá thành vào giá vốn, ngày cuối tháng. Phiếu đảo lưu cùng dấu với chứng từ gốc nên đổi dấu ở đây.
select v.tenant_id, c.doc_date, 'COSTING', null, null, v.item_id, 0, 0, 0,
    case when c.reversal_of_id is null then v.amount else -v.amount end
from acc.costing_run_variance v
    join acc.costing_run c on c.tenant_id = v.tenant_id and c.id = v.costing_run_id
where v.target = 'COGS' and c.status = 'POSTED'
union all
-- Phần của hàng bán sau cuối tháng, ngày duyệt giá thành; đã mang dấu.
select v.tenant_id, v.entry_date, 'COSTING', null, null, v.item_id, 0, 0, 0, v.amount
from acc.costing_run_late_variance v
where v.target = 'COGS';

create or replace view bi.delivery_invoicing with (security_invoker = true) as
select d.tenant_id, d.id as delivery_line_id, d.delivered_on as entry_date, d.item_id, d.base_quantity as quantity, d.cost_amount as cost,
    d.org_unit_id
from sal.delivery_line d
union all
select d.tenant_id, d.id, m.doc_date, d.item_id, -d.base_quantity, -d.cost_amount, d.org_unit_id
from sal.delivery_line d
    join inv.stock_move m on m.tenant_id = d.tenant_id and m.reversal_of_id = d.stock_move_id
where d.reversed and m.status = 'POSTED'
union all
select l.tenant_id, l.delivery_line_id, i.einvoice_date, l.item_id, -l.quantity, -d.cost_amount * l.quantity / d.base_quantity, d.org_unit_id
from sal.invoice i
    join sal.invoice_line l on l.tenant_id = i.tenant_id and l.invoice_id = i.id
    join sal.delivery_line d on d.tenant_id = l.tenant_id and d.id = l.delivery_line_id
where i.status = 'POSTED'
union all
-- Hóa đơn bị thay thế trả lại phần của nó, hóa đơn mới lấy lại đúng phần đó: một lần giao chỉ bị trừ một lần.
select l.tenant_id, l.delivery_line_id, i.einvoice_date, l.item_id, l.quantity, d.cost_amount * l.quantity / d.base_quantity, d.org_unit_id
from sal.invoice i
    join sal.invoice_line l on l.tenant_id = i.tenant_id and l.invoice_id = i.replaces_id
    join sal.delivery_line d on d.tenant_id = l.tenant_id and d.id = l.delivery_line_id
where i.status = 'POSTED';
